package com.ownattitude.shop.service.order;

import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.enums.OrderStatus;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.repository.OrderRepository;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.product.ProductService;
import com.ownattitude.shop.service.stripeevent.StripeEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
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
        order = Order.builder().id(UUID.randomUUID()).paymentSessionId("cs_test_webhook")
            .total(new BigDecimal("10.00")).currency("eur").build();
        data = StripeWebhookData.builder().eventId("evt_test_application")
            .sessionId("cs_test_webhook").clientReferenceId(order.getId().toString())
            .amount(new BigDecimal("10.00")).currency("eur").build();
    }

    @Test
    void validPaymentMarksOrderPaid() {
        foundOrder();
        service.applyPaidCheckout(data);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(repository).save(order);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10", "10.0", "10.000"})
    void numericallyEqualAmountsAreAcceptedRegardlessOfDecimalScale(String amount) {
        foundOrder();
        data.setAmount(new BigDecimal(amount));
        service.applyPaidCheckout(data);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(repository).save(order);
    }

    @Test
    void duplicateEventSkipsOrderLookupAndSave() {
        when(events.claimEvent(data.getEventId())).thenReturn(false);
        service.applyPaidCheckout(data);
        verifyNoInteractions(repository);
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
        assertThatThrownBy(() -> service.applyPaidCheckout(data)).isInstanceOf(RuntimeException.class);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        verify(repository, never()).save(any());
    }

    @Test
    void laterEventForAlreadyPaidOrderDoesNotApplyTheTransitionAgain() {
        foundOrder();
        order.setStatus(OrderStatus.PAID);
        data.setEventId("evt_test_second_event_for_same_payment");
        service.applyPaidCheckout(data);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(repository, never()).save(any());
    }

    @Test
    void saveFailurePropagatesForTransactionRollback() {
        foundOrder();
        var failure = new IllegalStateException("Database update failed");
        when(repository.save(order)).thenThrow(failure);
        assertThatThrownBy(() -> service.applyPaidCheckout(data)).isSameAs(failure);
    }

    private void foundOrder() {
        when(events.claimEvent(anyString())).thenReturn(true);
        when(repository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
    }
}
