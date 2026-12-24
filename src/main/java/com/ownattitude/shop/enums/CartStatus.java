package com.ownattitude.shop.enums;


public enum CartStatus {
    ACTIVE,
    CHECKOUT_PENDING,
    CHECKED_OUT,
    ABANDONED;

    public boolean canTransitionTo(CartStatus target) {
        return switch (target) {
            case CHECKOUT_PENDING -> this == ACTIVE;
            case CHECKED_OUT -> this == ACTIVE || this == CHECKOUT_PENDING;
            case ACTIVE -> this == CHECKOUT_PENDING;
            case ABANDONED -> this == ACTIVE || this == CHECKOUT_PENDING;
        };
    }
}
