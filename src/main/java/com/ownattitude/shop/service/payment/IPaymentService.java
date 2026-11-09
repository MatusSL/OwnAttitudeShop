package com.ownattitude.shop.service.payment;

import com.ownattitude.shop.entity.Order;
import com.stripe.model.checkout.Session;

import java.util.UUID;

public interface IPaymentService {
    Session ensureCheckoutSession(Order order);

    String startCheckout(UUID userId, UUID idempotencyKey);
}
