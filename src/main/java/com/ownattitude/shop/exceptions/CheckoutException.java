package com.ownattitude.shop.exceptions;

import com.ownattitude.shop.enums.CheckoutStage;
import lombok.Getter;

import java.util.UUID;

@Getter
public class CheckoutException extends RuntimeException {
    private final CheckoutStage stage;
    private final UUID orderId;
    private final String paymentSessionId;

    public CheckoutException(String message, CheckoutStage stage, UUID orderId, Throwable cause) {
        this(message, stage, orderId, null, cause);
    }

    public CheckoutException(String message, CheckoutStage stage, UUID orderId,
                             String paymentSessionId, Throwable cause) {
        super(message, cause);
        this.stage = stage;
        this.orderId = orderId;
        this.paymentSessionId = paymentSessionId;
    }
}
