package com.ownattitude.shop.service.payment;

import java.util.UUID;

public interface IPaymentService {
    String startCheckout(UUID userId, UUID idempotencyKey);
}
