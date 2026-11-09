package com.ownattitude.shop.exceptions;

import com.ownattitude.shop.enums.CheckoutStage;
import lombok.Getter;

import java.util.UUID;

@Getter
public class CheckoutException extends RuntimeException {
    private final CheckoutStage stage;
    private final UUID orderId;

    public CheckoutException(String reason, CheckoutStage stage, UUID orderId, Throwable cause) {
        super(reason, cause);
        this.stage = stage;
        this.orderId = orderId;
    }
}
