package com.ownattitude.shop.service.order;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.dto.OrderItemDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.CartItem;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.entity.OrderItem;
import com.ownattitude.shop.enums.OrderStatus;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.repository.OrderRepository;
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
    public void applyPaidCheckout(StripeWebhookData data) throws ResourceNotFoundException {
        log.info("applyPaidCheckout started for data={}", data);

        UUID orderId = UUID.fromString(data.getClientReferenceId());
        String eventId = data.getEventId();
        boolean claimed = stripeEventService.claimEvent(eventId);

        if (!claimed) {
            log.debug("Skipping duplicated webhook={}", data);
            return;
        }

        Order order = getOrderByIdForUpdate(orderId);

        if (!verifyOrderAgainstWebhookData(data, order)) {
            log.debug(
                "Failed to verify webhook data against found order, data={} order={}",
                data, order
            );

            throw new RuntimeException("Failed to verify order");
        }

        if (order.getStatus() != OrderStatus.PAID) {
            order.setStatus(OrderStatus.PAID);
            orderRepository.save(order);

            productService.decreaseProductStock(order);
            cartService.checkoutCart(order.getCart());
            log.info("Order successfully updated to PAID and saved to DB");
        }
    }


    @Transactional
    public Order findOrCreateOrder(Cart cart, UUID idempotencyKey) {
        UUID userId = cart.getUser().getId();
        Optional<Order> optionalOrder = findByUserIdAndIdempotencyKey(userId, idempotencyKey);

        return optionalOrder.orElseGet(() -> createPendingCartOrder(cart, idempotencyKey));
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
    }

    @Override
    public Order getOrderById(UUID orderId) throws ResourceNotFoundException {
        return orderRepository.findById(orderId)
            .orElseThrow(() -> {
                log.error("Failed to find order by orderId={}", orderId);

                return new ResourceNotFoundException(
                    "Failed to find order", "order", orderId.toString()
                );
            });
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderDto> getAllOrders(Pageable pageable) {
        Page<UUID> idPage = orderRepository.findAllOrderIds(pageable);

        return getSortedOrderDtoPage(pageable, idPage);
    }


    @Override
    @Transactional(readOnly = true)
    public Page<OrderDto> getAllOrdersByUserId(UUID userId, Pageable pageable) {
        Page<UUID> idPage = orderRepository.findOrderIdsByUserIdAndStatus(userId, OrderStatus.PAID, pageable);

        return getSortedOrderDtoPage(pageable, idPage);
    }


    private Order createPendingCartOrder(Cart cart, UUID idempotencyKey) {
        cart = cartService.freezeForCheckout(cart.getId());
        Order order = createOrder(cart, idempotencyKey);
        assignOrderItems(cart, order);
        return orderRepository.save(order);
    }

    private boolean verifyOrderAgainstWebhookData(StripeWebhookData data, Order order) {
        if (data == null || order == null) {
            return false;
        }

        if (!verifyOrderPrice(data, order)) {
            return false;
        }

        if (!verifyPaymentSessionId(data, order)) {
            return false;
        }

        return verifyCurrency(data, order);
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
    private Page<OrderDto> getSortedOrderDtoPage(Pageable pageable, Page<UUID> uuidPage) {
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
            .userDisplayName(order.getUser().getDisplayName())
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
