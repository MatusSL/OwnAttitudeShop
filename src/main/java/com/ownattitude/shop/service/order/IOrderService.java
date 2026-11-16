package com.ownattitude.shop.service.order;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.enums.CheckoutOutcome;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.response.OrderResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Optional;
import java.util.UUID;

public interface IOrderService {
    Order findOrCreateOrder(Cart cart, UUID idempotencyKey);

    void applyCheckout(StripeWebhookData data, CheckoutOutcome outcome);

    Optional<Order> findByUserIdAndIdempotencyKey(UUID userId, UUID idempotencyKey);

    void attachPaymentSessionId(UUID orderId, String paymentSessionId);

    OrderResponse getAllOrders(Pageable pageable);

    OrderResponse getAllOrdersByUserId(UUID userId, Pageable pageable);

    Page<OrderDto> getSortedOrderDtoPage(Pageable pageable, Page<UUID> uuidPage);

    void reserveStock(Order order);

    void restoreStock(Order order);
}
