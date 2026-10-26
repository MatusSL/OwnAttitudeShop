package com.ownattitude.shop.service.order;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.dto.OrderItemDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.CartItem;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.entity.OrderItem;
import com.ownattitude.shop.enums.OrderStatus;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.repository.OrderRepository;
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


    @Transactional
    public Order findOrCreateOrder(Cart cart, UUID idempotencyKey) {
        UUID userId = cart.getUser().getId();
        Optional<Order> optionalOrder = findByUserIdAndIdempotencyKey(userId, idempotencyKey);

        return optionalOrder.orElseGet(() -> createPendingCartOrder(cart, idempotencyKey));
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<Order> findByUserIdAndIdempotencyKey(UUID userId, UUID idempotencyKey) {
        return orderRepository.findByUser_IdAndIdempotencyKey(userId, idempotencyKey);
    }


    @Override
    @Transactional
    public void attachPaymentSessionId(UUID orderId, String paymentSessionId) throws ResourceNotFoundException {
        Order order = orderRepository.findById(orderId)
            .orElseThrow(() -> {
                    log.debug(
                        "Failed to find order by id for payment session attachment orderId={}, paymentSessionId={}",
                        orderId,
                        paymentSessionId
                    );

                    return new ResourceNotFoundException(
                        "Failed to attach payment session id",
                        "order",
                        orderId.toString()
                    );
                }
            );

        order.setPaymentSessionId(paymentSessionId);
        orderRepository.save(order);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderDto> getAllOrders(Pageable pageable) {
        Page<UUID> idPage = orderRepository.findAllOrderIds(pageable);

        return getSortedOrderDtoPage(pageable, idPage);
    }


    @Override
    @Transactional(readOnly = true)
    public Page<OrderDto> getAllByUserId(UUID userId, Pageable pageable) {
        Page<UUID> idPage = orderRepository.findOrderIdsByUserIdAndStatus(userId, OrderStatus.PAID, pageable);

        return getSortedOrderDtoPage(pageable, idPage);
    }


    private Order createPendingCartOrder(Cart cart, UUID idempotencyKey) {
        Order order = createOrder(cart, idempotencyKey);
        assignOrderItems(cart, order);
        return orderRepository.save(order);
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
