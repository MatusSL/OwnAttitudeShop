package com.ownattitude.shop.service.payment;

import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.entity.OrderItem;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.order.OrderService;
import com.stripe.StripeClient;
import com.stripe.exception.StripeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Opt-in real SDK HTTP tests; start the local simulation using postman/README.md. */
@EnabledIfSystemProperty(named = "stripe.simulation.url", matches = ".+")
class StripeCheckoutHttpTest {
    private StripePaymentService payment;
    private OrderService orders;
    private CartService carts;
    private final UUID userId = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        String baseUrl = System.getProperty("stripe.simulation.url");
        assertThat(baseUrl).startsWith("http://127.0.0.1:");
        StripeClient stripe = StripeClient.builder().setApiKey("sk_test_local_simulation_only")
            .setApiBase(baseUrl).setMaxNetworkRetries(0).setConnectTimeout(2000).setReadTimeout(2000).build();
        orders = mock(OrderService.class);
        carts = mock(CartService.class);
        payment = new StripePaymentService(stripe, carts, orders);
        ReflectionTestUtils.setField(payment, "successUrl", "https://shop.example/success");
        ReflectionTestUtils.setField(payment, "cancelUrl", "https://shop.example/cancel");
    }

    @Test
    void realSdkEncodesRequestAndDecodesSession() {
        Order order = existingOrder(UUID.randomUUID());
        assertThat(payment.startCheckout(userId, key)).isEqualTo("https://checkout.stripe.test/" + order.getId());
        verify(orders).attachPaymentSessionId(order.getId(), "cs_test_" + order.getId().toString().replace("-", ""));
        verifyNoInteractions(carts);
    }

    @Test
    void retryWithReorderedCollectionStillMatchesSavedStripeRequest() {
        Order order = existingOrder(UUID.randomUUID());
        String firstUrl = payment.startCheckout(userId, key);
        Collections.reverse(order.getItems());
        assertThat(payment.startCheckout(userId, key)).isEqualTo(firstUrl);
        verify(orders, times(2)).attachPaymentSessionId(eq(order.getId()), anyString());
    }

    @Test
    void changedSnapshotsAreRejectedForSameStripeKey() {
        Order order = existingOrder(UUID.randomUUID());
        payment.startCheckout(userId, key);
        order.getItems().getFirst().setUnitPrice(new BigDecimal("99.99"));
        assertThatThrownBy(() -> payment.startCheckout(userId, key))
            .isInstanceOf(IllegalStateException.class)
            .hasCauseInstanceOf(StripeException.class)
            .satisfies(failure -> assertThat(((StripeException) failure.getCause()).getStatusCode()).isEqualTo(400));
        verify(orders).attachPaymentSessionId(eq(order.getId()), anyString());
    }

    @Test
    void invalidRequestResponseDoesNotAttachSession() {
        existingOrder(UUID.fromString("00000000-0000-0000-0000-000000000400"));
        assertThatThrownBy(() -> payment.startCheckout(userId, key))
            .isInstanceOf(IllegalStateException.class)
            .hasCauseInstanceOf(StripeException.class)
            .satisfies(failure -> assertThat(((StripeException) failure.getCause()).getStatusCode()).isEqualTo(400));
        verify(orders, never()).attachPaymentSessionId(any(), any());
    }

    @Test
    void unavailableStripeResponseDoesNotAttachSession() {
        existingOrder(UUID.fromString("00000000-0000-0000-0000-000000000503"));
        assertThatThrownBy(() -> payment.startCheckout(userId, key))
            .isInstanceOf(IllegalStateException.class)
            .hasCauseInstanceOf(StripeException.class)
            .satisfies(failure -> assertThat(((StripeException) failure.getCause()).getStatusCode()).isEqualTo(503));
        verify(orders, never()).attachPaymentSessionId(any(), any());
    }

    private Order existingOrder(UUID id) {
        Order order = Order.builder().id(id).currency("eur").total(new BigDecimal("99.75")).build();
        order.addItem(OrderItem.builder().id(new UUID(0, 2)).productName("Saved hoodie")
            .unitPrice(new BigDecimal("49.95")).quantity(1).build());
        order.addItem(OrderItem.builder().id(new UUID(0, 1)).productName("Saved shirt")
            .unitPrice(new BigDecimal("24.90")).quantity(2).build());
        when(orders.findByUserIdAndIdempotencyKey(userId, key)).thenReturn(Optional.of(order));
        return order;
    }
}
