package com.ownattitude.shop.service.order;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.dto.OrderItemDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.CartItem;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.entity.OrderItem;
import com.ownattitude.shop.enums.CheckoutOutcome;
import com.ownattitude.shop.enums.OrderStatus;
import com.ownattitude.shop.enums.WebhookStage;
import com.ownattitude.shop.exceptions.OrderVerificationException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.exceptions.WebhookException;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.repository.OrderRepository;
import com.ownattitude.shop.response.OrderResponse;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.product.ProductService;
import com.ownattitude.shop.service.stripeevent.StripeEventService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService implements IOrderService {
    private final OrderRepository orderRepository;

    private final CartService cartService;
    private final ProductService productService;
    private final StripeEventService stripeEventService;


    @Override
    @Transactional
    public void applyCheckout(StripeWebhookData data, CheckoutOutcome outcome) {
        log.info("Applying checkout, eventId={}, outcome={}", data.getEventId(), outcome);

        WebhookStage stage = WebhookStage.EVENT_CLAIM;
        UUID orderId = null;
        try {
            if (eventAlreadyClaimed(data)) {
                return;
            }

            stage = WebhookStage.ORDER_LOOKUP;
            orderId = UUID.fromString(data.getClientReferenceId());
            Order order = getOrderByIdForUpdate(orderId);

            stage = WebhookStage.ORDER_VERIFICATION;
            verifyOrderAgainstWebhookData(data, order);

            stage = WebhookStage.CHECKOUT_APPLICATION;
            switch (outcome) {
                case PAID -> applyPaidCheckout(order, data);
                case UNSUCCESSFUL -> applyUnsuccessfulCheckout(order, data);
            }
        } catch (RuntimeException cause) {
            throw new WebhookException("Failed to apply checkout during " + stage, stage, orderId,
                data.getEventId(), data.getSessionId(), cause);
        }
    }

    private void applyPaidCheckout(Order order, StripeWebhookData data) {
        OrderStatus orderStatus = order.getStatus();
        if (orderStatus == OrderStatus.PAID) {
            return; //Another success event for the same order
        }

        if (orderStatus != OrderStatus.PENDING_PAYMENT) {
            throw new IllegalStateException(
                "Paid checkout requires payment reconciliation"
            );
        }

        updateOrderWithWebhookData(order, data);
        order.setStatus(OrderStatus.PAID);
        orderRepository.save(order);

        cartService.checkoutCart(order.getCart());
        log.debug("Successfully applied successful checkout to order={}", order.getId());
    }

    private void applyUnsuccessfulCheckout(Order order, StripeWebhookData data) {
        OrderStatus orderStatus = order.getStatus();
        if (orderStatus == OrderStatus.CANCELLED) {
            return; //Another unsuccessful event for this order
        }

        if (orderStatus != OrderStatus.PENDING_PAYMENT) {
            throw new IllegalStateException("Unsuccessful checkout requires status reconciliation");
        }

        updateOrderWithWebhookData(order, data);
        order.setStatus(OrderStatus.CANCELLED);
        orderRepository.save(order);

        restoreStock(order);
        log.debug("Successfully applied unsuccessful checkout to order={}", order.getId());
    }

    private boolean eventAlreadyClaimed(StripeWebhookData data) {
        boolean claimed = stripeEventService.claimEvent(data.getEventId());

        if (claimed) {
            return false;
        }

        log.debug("Skipping duplicated eventId={}", data.getEventId());
        return true;
    }


    @Transactional
    public Order findOrCreateOrder(Cart cart, UUID idempotencyKey) {
        UUID userId = cart.getUser().getId();
        Optional<Order> optionalOrder = findByUserIdAndIdempotencyKey(userId, idempotencyKey);

        return optionalOrder.orElseGet(() -> createPendingCartOrder(cart, idempotencyKey));
    }


    private void updateOrderWithWebhookData(Order order, StripeWebhookData data) {
        order.setBuyerName(data.getBuyerName());
        order.setBuyerPhone(data.getBuyerPhone());
        order.setBuyerEmail(data.getBuyerEmail());

        order.setShippingRecipientName(data.getShippingRecipientName());
        order.setShippingAddressLine1(data.getShippingAddressLine1());
        order.setShippingAddressLine2(data.getShippingAddressLine2());

        order.setShippingCity(data.getShippingCity());
        order.setShippingState(data.getShippingState());
        order.setShippingCountry(data.getShippingCountry());
        order.setShippingPostalCode(data.getShippingPostalCode());
    }


    private Order getOrderByIdForUpdate(UUID orderId) {
        return orderRepository.findByIdForUpdate(orderId)
            .orElseThrow(() -> new ResourceNotFoundException(
                    "Failed to find order by id for update", "order", orderId.toString()
                )
            );
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<Order> findByUserIdAndIdempotencyKey(UUID userId, UUID idempotencyKey) {
        return orderRepository.findByUser_IdAndIdempotencyKey(userId, idempotencyKey);
    }


    @Override
    @Transactional
    public void attachPaymentSessionId(UUID orderId, String paymentSessionId) throws IllegalStateException {
        Order order = getOrderByIdForUpdate(orderId);

        if (order.getPaymentSessionId() != null && !order.getPaymentSessionId().equals(paymentSessionId)) {
            throw new IllegalStateException("Order is already attached to another payment session");
        }

        order.setPaymentSessionId(paymentSessionId);
        orderRepository.save(order);
        log.info("Payment session id successfully attached");
    }


    @Override
    @Transactional(readOnly = true)
    public OrderResponse getAllOrders(Pageable pageable) {
        Page<UUID> idPage = orderRepository.findAllOrderIds(pageable);

        Page<OrderDto> sortedPage = getSortedOrderDtoPage(pageable, idPage);
        return getOrderResponse(sortedPage);
    }


    @Override
    @Transactional(readOnly = true)
    public OrderResponse getAllOrdersByUserId(UUID userId, Pageable pageable) {
        Page<UUID> idPage = orderRepository.findOrderIdsByUserIdAndStatus(userId, OrderStatus.PAID, pageable);

        Page<OrderDto> sortedPage = getSortedOrderDtoPage(pageable, idPage);
        return getOrderResponse(sortedPage);
    }

    @Override
    public void reserveStock(Order order) {
        productService.reserveStock(order);
        log.info("Stock successfully reserved for orderId={}", order.getId());
    }

    @Override
    public void restoreStock(Order order) throws IllegalStateException {
        productService.restoreStock(order);
        log.info("Stock successfully restored for orderId={}", order.getId());
    }

    private static OrderResponse getOrderResponse(Page<OrderDto> orderDtoPage) {
        return OrderResponse.builder()
            .content(orderDtoPage.getContent())
            .page(orderDtoPage.getNumber())
            .size(orderDtoPage.getSize())
            .totalElements(orderDtoPage.getTotalElements())
            .totalPages(orderDtoPage.getTotalPages())
            .build();
    }


    private Order createPendingCartOrder(Cart cart, UUID idempotencyKey) {
        cart = cartService.freezeForCheckout(cart.getId());

        Order order = createOrder(cart, idempotencyKey);
        assignOrderItems(cart, order);

        reserveStock(order);

        return orderRepository.save(order);
    }

    private void verifyOrderAgainstWebhookData(StripeWebhookData data, Order order) throws OrderVerificationException {
        if (data == null || order == null) {
            log.error("Order verification failed: missing webhook data or order");

            String missingInput = data == null ? "webhookData" : "order";
            throw new OrderVerificationException(
                "Missing required input", missingInput, "non-null", null
            );
        }

        if (!verifyOrderPrice(data, order)) {
            log.error(
                "Order amount mismatch: orderId={} eventId={} expected={} actual={}",
                order.getId(), data.getEventId(),
                order.getTotal(), data.getAmount()
            );
            throw new OrderVerificationException(
                "Order amount mismatch", "amount", order.getTotal(), data.getAmount()
            );
        }

        if (!verifyPaymentSessionId(data, order)) {
            log.error(
                "Order session mismatch: orderId={} eventId={} expected={} actual={}",
                order.getId(), data.getEventId(),
                order.getPaymentSessionId(), data.getSessionId()
            );
            throw new OrderVerificationException(
                "Order session mismatch", "sessionId", order.getPaymentSessionId(), data.getSessionId()
            );
        }

        if (!verifyCurrency(data, order)) {
            log.error(
                "Order currency mismatch: orderId={} eventId={} expected={} actual={}",
                order.getId(), data.getEventId(),
                order.getCurrency(), data.getCurrency()
            );
            throw new OrderVerificationException(
                "Order currency mismatch", "currency", order.getCurrency(), data.getCurrency()
            );
        }
    }

    private static boolean verifyCurrency(StripeWebhookData data, Order order) {
        String dataCurrency = data.getCurrency();
        String orderCurrency = order.getCurrency();
        return dataCurrency.equals(orderCurrency);
    }

    private static boolean verifyPaymentSessionId(StripeWebhookData data, Order order) {
        String sessionId = data.getSessionId();
        String paymentSessionId = order.getPaymentSessionId();
        return sessionId.equals(paymentSessionId);
    }

    private static boolean verifyOrderPrice(StripeWebhookData data, Order order) {
        BigDecimal dataAmount = data.getAmount();
        BigDecimal orderTotal = order.getTotal();
        return dataAmount.compareTo(orderTotal) == 0;
    }


    @NonNull
    @Override
    public Page<OrderDto> getSortedOrderDtoPage(Pageable pageable, Page<UUID> uuidPage) {
        if (uuidPage.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, uuidPage.getTotalElements());
        }

        List<Order> orderPage = orderRepository.findAllByIdIn(uuidPage.getContent());

        Map<UUID, Order> ordersById = orderPage.stream()
            .collect(Collectors.toMap(Order::getId, Function.identity()));

        return uuidPage.map(id -> toDto(ordersById.get(id)));
    }


    private static void assignOrderItems(Cart cart, Order order) {
        cart.getItems()
            .forEach(item -> {
                var product = item.getProduct();

                order.addItem(
                    OrderItem.builder()
                        .product(product)
                        .productName(product.getName())
                        .unitPrice(product.getPrice())
                        .quantity(item.getQuantity())
                        .build()
                );
            });
    }

    private Order createOrder(Cart cart, UUID idempotencyKey) {
        return Order.builder()
            .user(cart.getUser())
            .cart(cart)
            .total(
                cart.getItems()
                    .stream()
                    .map(this::getCartItemValue)
                    .reduce(BigDecimal::add)
                    .orElse(BigDecimal.ZERO)
            )
            .idempotencyKey(idempotencyKey)
            .currency("eur")
            .build();
    }

    private @NonNull BigDecimal getCartItemValue(CartItem item) {
        return item.getProduct().getPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
    }

    private OrderItemDto toDto(OrderItem item) {
        return OrderItemDto.builder()
            .id(item.getId())
            .productId(item.getProduct().getId())
            .productName(item.getProductName())
            .unitPrice(item.getUnitPrice())
            .quantity(item.getQuantity())
            .build();
    }

    private OrderDto toDto(Order order) {
        return OrderDto.builder()
            .id(order.getId())
            .userDisplayName(order.getBuyerName())
            .items(
                order.getItems()
                    .stream()
                    .map(this::toDto)
                    .toList()
            )
            .status(order.getStatus())
            .total(order.getTotal())
            .currency(order.getCurrency())
            .build();
    }

}
