package com.ownattitude.shop.service.order;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.Order;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

public interface IOrderService {
    Order createPendingCartOrder(Cart cart);

    void attachPaymentSessionId(UUID orderId, String paymentSessionId);

    Page<OrderDto> getAllOrders(Pageable pageable);

    Page<OrderDto> getAllByUserId(UUID userId, Pageable pageable);
}
