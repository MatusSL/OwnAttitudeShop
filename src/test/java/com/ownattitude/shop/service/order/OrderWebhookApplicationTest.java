package com.ownattitude.shop.service.order;

import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.enums.CheckoutOutcome;
import com.ownattitude.shop.enums.OrderStatus;
import com.ownattitude.shop.enums.WebhookStage;
import com.ownattitude.shop.exceptions.OrderVerificationException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.exceptions.WebhookException;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.repository.OrderRepository;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.product.ProductService;
import com.ownattitude.shop.service.stripeevent.StripeEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderWebhookApplicationTest {
    @Mock
    private OrderRepository repository;
    @Mock
    private StripeEventService events;

    @Mock
    private CartService cartService;
    @Mock
    private ProductService productService;

    private OrderService service;
    private Order order;
    private StripeWebhookData data;

    @BeforeEach
    void setUp() {
        service = new OrderService(repository, cartService, productService, events);
        order = Order.builder().id(UUID.randomUUID()).cart(Cart.builder().id(UUID.randomUUID()).build()).paymentSessionId("cs_test_webhook")
            .total(new BigDecimal("10.00")).currency("eur").build();
        data = StripeWebhookData.builder().eventId("evt_test_application")
            .sessionId("cs_test_webhook").clientReferenceId(order.getId().toString())
            .amount(new BigDecimal("10.00")).currency("eur").build();
    }

    @ParameterizedTest
    @CsvSource({"PAID,PAID", "UNSUCCESSFUL,CANCELLED"})
    void validCheckoutAppliesOutcomeAndCustomerDetails(CheckoutOutcome outcome, OrderStatus status) {
        foundOrder();
        data.setBuyerName("Test Buyer");
        data.setBuyerEmail("buyer@example.test");
        data.setBuyerPhone("+421900000000");
        data.setShippingRecipientName("Test Recipient");
        data.setShippingAddressLine1("Test Street 1");
        data.setShippingAddressLine2("Unit 2");
        data.setShippingCity("Bratislava");
        data.setShippingState("Bratislava");
        data.setShippingCountry("SK");
        data.setShippingPostalCode("81101");

        service.applyCheckout(data, outcome);

        assertThat(order.getStatus()).isEqualTo(status);
        assertThat(order).extracting("buyerName", "buyerEmail", "buyerPhone",
                "shippingRecipientName", "shippingAddressLine1", "shippingAddressLine2",
                "shippingCity", "shippingState", "shippingCountry", "shippingPostalCode")
            .containsExactly("Test Buyer", "buyer@example.test", "+421900000000",
                "Test Recipient", "Test Street 1", "Unit 2", "Bratislava", "Bratislava", "SK", "81101");
        verify(repository).save(order);
        if (outcome == CheckoutOutcome.PAID) {
            verify(cartService).checkoutCart(order.getCart());
            verifyNoInteractions(productService);
        } else {
            verify(productService).restoreStock(order);
            verify(cartService).restoreCart(order.getCart());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"10", "10.0", "10.000"})
    void numericallyEqualAmountsAreAcceptedRegardlessOfDecimalScale(String amount) {
        foundOrder();
        data.setAmount(new BigDecimal(amount));
        service.applyCheckout(data, CheckoutOutcome.PAID);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(repository).save(order);
    }

    @ParameterizedTest
    @EnumSource(CheckoutOutcome.class)
    void duplicateEventSkipsOrderLookupAndSave(CheckoutOutcome outcome) {
        when(events.claimEvent(data.getEventId())).thenReturn(false);
        service.applyCheckout(data, outcome);
        verifyNoInteractions(repository, cartService, productService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"amount", "session", "currency"})
    void mismatchedPaymentMustFailRatherThanReturnSuccess(String field) {
        foundOrder();
        switch (field) {
            case "amount" -> data.setAmount(new BigDecimal("9.99"));
            case "session" -> data.setSessionId("cs_test_other_order");
            case "currency" -> data.setCurrency("usd");
        }
        assertThatThrownBy(() -> service.applyCheckout(data, CheckoutOutcome.PAID))
            .isInstanceOfSatisfying(WebhookException.class, failure -> {
                assertContext(failure, WebhookStage.ORDER_VERIFICATION);
                assertThat(failure.getCause()).isInstanceOf(OrderVerificationException.class);
            });
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @CsvSource({"PAID,PAID", "UNSUCCESSFUL,CANCELLED"})
    void laterEventForTerminalOrderDoesNotApplyTransitionOrClearDetails(CheckoutOutcome outcome, OrderStatus status) {
        foundOrder();
        order.setStatus(status);
        order.setBuyerEmail("saved@example.test");
        data.setEventId("evt_test_second_event_for_same_payment");
        service.applyCheckout(data, outcome);
        assertThat(order.getStatus()).isEqualTo(status);
        assertThat(order.getBuyerEmail()).isEqualTo("saved@example.test");
        verify(repository, never()).save(any());
        verifyNoInteractions(cartService, productService);
    }

    @Test
    void saveFailurePropagatesForTransactionRollback() {
        foundOrder();
        var failure = new IllegalStateException("Database update failed");
        when(repository.save(order)).thenThrow(failure);
        assertThatThrownBy(() -> service.applyCheckout(data, CheckoutOutcome.PAID))
            .isInstanceOfSatisfying(WebhookException.class, exception -> {
                assertContext(exception, WebhookStage.CHECKOUT_APPLICATION);
                assertThat(exception.getCause()).isSameAs(failure);
            });
        verifyNoInteractions(cartService, productService);
    }

    @Test
    void missingOrderRetainsLookupContextAndCause() {
        when(events.claimEvent(data.getEventId())).thenReturn(true);
        assertThatThrownBy(() -> service.applyCheckout(data, CheckoutOutcome.PAID))
            .isInstanceOfSatisfying(WebhookException.class, failure -> {
                assertContext(failure, WebhookStage.ORDER_LOOKUP);
                assertThat(failure.getCause()).isInstanceOf(ResourceNotFoundException.class);
            });
        verifyNoInteractions(cartService, productService);
    }

    @Test
    void malformedOrderReferenceIsClassifiedAsLookupFailure() {
        when(events.claimEvent(data.getEventId())).thenReturn(true);
        data.setClientReferenceId("invalid-order-id");
        assertThatThrownBy(() -> service.applyCheckout(data, CheckoutOutcome.PAID))
            .isInstanceOfSatisfying(WebhookException.class, failure -> {
                assertThat(failure.getStage()).isEqualTo(WebhookStage.ORDER_LOOKUP);
                assertThat(failure.getOrderId()).isNull();
                assertThat(failure.getEventId()).isEqualTo(data.getEventId());
                assertThat(failure.getCause()).isInstanceOf(IllegalArgumentException.class);
            });
        verifyNoInteractions(repository, cartService, productService);
    }

    @Test
    void eventClaimFailureRetainsOriginalCause() {
        var cause = new IllegalStateException("Database unavailable");
        when(events.claimEvent(data.getEventId())).thenThrow(cause);
        assertThatThrownBy(() -> service.applyCheckout(data, CheckoutOutcome.PAID))
            .isInstanceOfSatisfying(WebhookException.class, failure -> {
                assertThat(failure.getStage()).isEqualTo(WebhookStage.EVENT_CLAIM);
                assertThat(failure.getCause()).isSameAs(cause);
                assertThat(failure.getEventId()).isEqualTo(data.getEventId());
            });
        verifyNoInteractions(repository, cartService, productService);
    }

    @ParameterizedTest
    @CsvSource({"PAID,CANCELLED", "UNSUCCESSFUL,PAID"})
    void conflictingOutcomeRequiresReconciliation(CheckoutOutcome outcome, OrderStatus status) {
        foundOrder();
        order.setStatus(status);
        assertThatThrownBy(() -> service.applyCheckout(data, outcome))
            .isInstanceOfSatisfying(WebhookException.class, failure -> {
                assertContext(failure, WebhookStage.CHECKOUT_APPLICATION);
                assertThat(failure.getCause()).isInstanceOf(IllegalStateException.class);
            });
        assertThat(order.getStatus()).isEqualTo(status);
        verify(repository, never()).save(any());
        verifyNoInteractions(cartService, productService);
    }

    private void assertContext(WebhookException failure, WebhookStage stage) {
        assertThat(failure.getStage()).isEqualTo(stage);
        assertThat(failure.getOrderId()).isEqualTo(order.getId());
        assertThat(failure.getEventId()).isEqualTo(data.getEventId());
        assertThat(failure.getPaymentSessionId()).isEqualTo(data.getSessionId());
    }

    private void foundOrder() {
        when(events.claimEvent(anyString())).thenReturn(true);
        when(repository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
    }
}
