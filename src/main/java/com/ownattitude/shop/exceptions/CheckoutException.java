package com.ownattitude.shop.exceptions;

import lombok.Getter;

import java.util.UUID;

@Getter
public class CheckoutException extends RuntimeException {
    private final Stage stage;
    private final UUID orderId;

    public enum Stage {
        SESSION_CREATION,
        SESSION_ATTACHMENT,
        SESSION_EXPIRATION,
        ORDER_CREATION
    }

    public CheckoutException(String reason, Stage stage, UUID orderId, Throwable cause) {
        super(reason, cause);
        this.stage = stage;
        this.orderId = orderId;
    }
}
