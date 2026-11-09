package com.ownattitude.shop.service.order;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.model.StripeWebhookData;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Optional;
import java.util.UUID;

public interface IOrderService {
    Order findOrCreateOrder(Cart cart, UUID idempotencyKey);

    void applyPaidCheckout(StripeWebhookData data);

    void applyUnsuccessfulCheckout(StripeWebhookData data);

    Optional<Order> findByUserIdAndIdempotencyKey(UUID userId, UUID idempotencyKey);

    void attachPaymentSessionId(UUID orderId, String paymentSessionId);

    Page<OrderDto> getAllOrders(Pageable pageable);

    Page<OrderDto> getAllOrdersByUserId(UUID userId, Pageable pageable);

    void reserveStock(Order order);

    void restoreStock(Order order);
}
