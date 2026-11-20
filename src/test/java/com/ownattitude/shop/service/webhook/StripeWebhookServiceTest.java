package com.ownattitude.shop.service.webhook;

import com.ownattitude.shop.enums.CheckoutOutcome;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.service.order.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

import static com.ownattitude.shop.support.SignedStripeEvent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripeWebhookServiceTest {
    @Mock
    private OrderService orders;
    private StripeWebhookService service;
    private final String orderId = UUID.randomUUID().toString();

    @BeforeEach
    void setUp() {
        service = new StripeWebhookService(orders);
        ReflectionTestUtils.setField(service, "stripeSecret", SECRET);
    }

    @ParameterizedTest
    @CsvSource({"59760,597.60", "2490,24.90", "1000,10.00", "50,0.50"})
    void convertsStripeCentsToTheSameEuroUnitAsSavedOrders(long cents, String euros) {
        String body = paid(cents);
        service.handleWebhook(body, signature(body));
        assertThat(capturedData().getAmount()).isEqualByComparingTo(euros);
    }

    @ParameterizedTest
    @ValueSource(strings = {"checkout.session.completed", "checkout.session.async_payment_succeeded"})
    void forwardsVerifiedEventAndSessionIdentifiers(String type) {
        String body = checkout("evt_test_identifiers", type, orderId, 2490, "paid").toString();
        service.handleWebhook(body, signature(body));
        var data = capturedData();
        assertThat(data.getEventId()).isEqualTo("evt_test_identifiers");
        assertThat(data.getClientReferenceId()).isEqualTo(orderId);
        assertThat(data.getSessionId()).isEqualTo("cs_test_webhook");
        assertThat(data.getCurrency()).isEqualTo("eur");
    }

    @ParameterizedTest
    @ValueSource(strings = {"unpaid", "no_payment_required"})
    void doesNotPayOrderForCompletedSessionThatIsNotPaid(String status) {
        String body = checkout("evt_test_unpaid", "checkout.session.completed", orderId, 2490, status).toString();
        service.handleWebhook(body, signature(body));
        verifyNoInteractions(orders);
    }

    @ParameterizedTest
    @ValueSource(strings = {"payment_intent.succeeded", "payment_intent.payment_failed"})
    void unrelatedVerifiedEventDoesNotApplyPayment(String type) {
        String body = checkout("evt_test_ignored", type, orderId, 2490, "paid").toString();
        service.handleWebhook(body, signature(body));
        verifyNoInteractions(orders);
    }

    @ParameterizedTest
    @ValueSource(strings = {"checkout.session.expired", "checkout.session.async_payment_failed"})
    void unsuccessfulCheckoutReachesCancellationEvenThoughPaymentIsUnpaid(String type) {
        String body = checkout("evt_test_unsuccessful", type, orderId, 2490, "unpaid").toString();

        service.handleWebhook(body, signature(body));

        var captor = ArgumentCaptor.forClass(StripeWebhookData.class);
        verify(orders).applyCheckout(captor.capture(), eq(CheckoutOutcome.UNSUCCESSFUL));
        assertThat(captor.getValue().getEventId()).isEqualTo("evt_test_unsuccessful");
        assertThat(captor.getValue().getClientReferenceId()).isEqualTo(orderId);
        assertThat(captor.getValue().getSessionId()).isEqualTo("cs_test_webhook");
        assertThat(captor.getValue().getAmount()).isEqualByComparingTo("24.90");
        assertThat(captor.getValue().getCurrency()).isEqualTo("eur");
        verifyNoMoreInteractions(orders);
    }

    @Test
    void invalidSignatureReturnsBadRequestAndNeverTouchesOrder() {
        assertBadRequest(paid(2490), "t=1,v1=invalid");
    }

    @Test
    void signatureFromDifferentSecretIsRejected() {
        String body = paid(2490);
        assertBadRequest(body, signature(body, "whsec_wrong_secret", Instant.now().getEpochSecond()));
    }

    @Test
    void oldSignedRequestIsRejected() {
        String body = paid(2490);
        assertBadRequest(body, signature(body, SECRET, Instant.now().minusSeconds(600).getEpochSecond()));
    }

    @Test
    void changingBodyAfterSigningIsRejected() {
        String body = paid(2490);
        assertBadRequest(body.replace("2490", "9900"), signature(body));
    }

    @Test
    void signedMalformedJsonReturnsBadRequestRatherThanGsonException() {
        String body = "{\"id\": \"evt_test_broken\", \"data\": ";
        assertBadRequest(body, signature(body));
    }

    @Test
    void incompatibleEventVersionIsNotSilentlyAcknowledged() {
        var event = checkout("evt_test_version", "checkout.session.completed", orderId, 2490, "paid");
        event.addProperty("api_version", "2017-01-27");
        String body = event.toString();
        assertThatThrownBy(() -> service.handleWebhook(body, signature(body)))
            .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(orders);
    }

    @Test
    void wrongObjectTypeIsNotSilentlyAcknowledged() {
        var event = checkout("evt_test_wrong_object", "checkout.session.completed", orderId, 2490, "paid");
        event.getAsJsonObject("data").getAsJsonObject("object").addProperty("object", "payment_intent");
        String body = event.toString();
        assertThatThrownBy(() -> service.handleWebhook(body, signature(body)))
            .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(orders);
    }

    @Test
    void businessFailurePropagatesSoDeliveryIsNotAcknowledged() {
        var failure = new IllegalStateException("Database update failed");
        doThrow(failure).when(orders).applyCheckout(any(), eq(CheckoutOutcome.PAID));
        String body = paid(2490);
        assertThatThrownBy(() -> service.handleWebhook(body, signature(body))).isSameAs(failure);
    }

    private String paid(long cents) {
        return checkout("evt_test_paid", "checkout.session.completed", orderId, cents, "paid").toString();
    }

    private StripeWebhookData capturedData() {
        var captor = ArgumentCaptor.forClass(StripeWebhookData.class);
        verify(orders).applyCheckout(captor.capture(), eq(CheckoutOutcome.PAID));
        return captor.getValue();
    }

    private void assertBadRequest(String body, String header) {
        assertThatThrownBy(() -> service.handleWebhook(body, header))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        verifyNoInteractions(orders);
    }
}
