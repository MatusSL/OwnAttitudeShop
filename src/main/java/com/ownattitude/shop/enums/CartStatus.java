package com.ownattitude.shop.enums;

/**
 * Cart lifecycle. Allowed transitions:
 * <pre>
 * ACTIVE ──checkout started──▶ CHECKOUT_PENDING ──paid webhook──▶ CHECKED_OUT
 *                              (re-freezing a pending cart is allowed for retries)
 * ACTIVE ──paid webhook──────▶ CHECKED_OUT   (legacy orders created before CHECKOUT_PENDING)
 * </pre>
 * ABANDONED exists in the database enum but nothing sets it yet.
 * See docs/state-machines.md.
 */
public enum CartStatus {
    ACTIVE,
    CHECKOUT_PENDING,
    CHECKED_OUT,
    ABANDONED;

    public boolean canTransitionTo(CartStatus target) {
        return switch (target) {
            case CHECKOUT_PENDING -> this == ACTIVE || this == CHECKOUT_PENDING;
            case CHECKED_OUT -> this == ACTIVE || this == CHECKOUT_PENDING;
            case ACTIVE, ABANDONED -> false;
        };
    }
}
