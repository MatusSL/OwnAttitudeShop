package com.ownattitude.shop.enums;

/**
 * Order lifecycle. Allowed transitions:
 * <pre>
 * PENDING_PAYMENT ──paid webhook──────────────▶ PAID       (terminal)
 * PENDING_PAYMENT ──expired/failed webhook────▶ CANCELLED  (terminal, stock restored)
 * </pre>
 * Re-applying the current status is an idempotent no-op handled by callers.
 * See docs/state-machines.md.
 */
public enum OrderStatus {
    PAID,
    CANCELLED,
    PENDING_PAYMENT;

    public boolean canTransitionTo(OrderStatus target) {
        return this == PENDING_PAYMENT && (target == PAID || target == CANCELLED);
    }
}
