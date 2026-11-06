package com.ownattitude.shop.exceptions;

import lombok.Getter;

@Getter
public class OrderVerificationException extends RuntimeException {
    private final String reason;
    private final String field;
    private final Object expectedValue;
    private final Object actualValue;

    public OrderVerificationException(String reason, String field, Object expectedValue, Object actualValue) {
        super("Failed to verify order");

        this.reason = reason;
        this.field = field;
        this.expectedValue = expectedValue;
        this.actualValue = actualValue;
    }
}
