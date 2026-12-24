package com.ownattitude.shop.enums;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Pins the full transition tables; update docs/state-machines.md when these change. */
class StatusTransitionTest {

    @Test
    void orderTransitionsOnlyLeavePendingPaymentForATerminalStatus() {
        Map<OrderStatus, Set<OrderStatus>> allowed = Map.of(
            OrderStatus.PENDING_PAYMENT, EnumSet.of(OrderStatus.PAID, OrderStatus.CANCELLED),
            OrderStatus.PAID, EnumSet.noneOf(OrderStatus.class),
            OrderStatus.CANCELLED, EnumSet.noneOf(OrderStatus.class)
        );

        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                assertThat(from.canTransitionTo(to)).as(from + " -> " + to)
                    .isEqualTo(allowed.get(from).contains(to));
            }
        }
    }

    @Test
    void cartTransitionsMatchTheCheckoutFlow() {
        Map<CartStatus, Set<CartStatus>> allowed = Map.of(
            CartStatus.ACTIVE, EnumSet.of(CartStatus.CHECKOUT_PENDING, CartStatus.CHECKED_OUT, CartStatus.ABANDONED),
            CartStatus.CHECKOUT_PENDING, EnumSet.of(CartStatus.ACTIVE, CartStatus.CHECKED_OUT, CartStatus.ABANDONED),
            CartStatus.CHECKED_OUT, EnumSet.noneOf(CartStatus.class),
            CartStatus.ABANDONED, EnumSet.noneOf(CartStatus.class)
        );

        for (CartStatus from : CartStatus.values()) {
            for (CartStatus to : CartStatus.values()) {
                assertThat(from.canTransitionTo(to)).as(from + " -> " + to)
                    .isEqualTo(allowed.get(from).contains(to));
            }
        }
    }
}
