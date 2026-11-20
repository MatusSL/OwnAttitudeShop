package com.ownattitude.shop.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.exceptions.OrderVerificationException;
import com.ownattitude.shop.repository.OrderRepository;
import com.ownattitude.shop.service.order.OrderService;
import com.ownattitude.shop.service.stripeevent.StripeEventService;
import com.ownattitude.shop.service.webhook.StripeWebhookService;
import com.ownattitude.shop.support.SignedStripeEvent;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StripeWebhookFailureLoggingTest {
    private static final String EVENT_ID = "evt_test_failure_logging";
    private static final String EVENT_TYPE = "checkout.session.completed";

    private final UUID orderId = UUID.randomUUID();
    private final Logger logger = (Logger) LoggerFactory.getLogger("com.ownattitude.shop");
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private Level previousLevel;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var repository = mock(OrderRepository.class);
        var events = mock(StripeEventService.class);
        var order = Order.builder()
            .id(orderId)
            .paymentSessionId("cs_test_webhook")
            .total(new BigDecimal("24.91"))
            .currency("eur")
            .build();
        when(events.claimEvent(EVENT_ID)).thenReturn(true);
        when(repository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        var webhook = new StripeWebhookService(new OrderService(repository, null, null, events));
        ReflectionTestUtils.setField(webhook, "stripeSecret", SignedStripeEvent.SECRET);
        mvc = MockMvcBuilders.standaloneSetup(new StripeWebhookController(webhook))
            .addPlaceholderValue("api.prefix", "/api/v1")
            .setControllerAdvice(new ApiExceptionHandler(Optional.of(meterRegistry)))
            .build();

        previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(previousLevel);
        appender.stop();
        meterRegistry.close();
    }

    @Test
    void verificationFailureLogsWrapperAndMismatchContextOnce() throws Exception {
        String payload = SignedStripeEvent.checkout(EVENT_ID, EVENT_TYPE, orderId.toString(), 2490, "paid")
            .toString();

        deliver(payload, SignedStripeEvent.signature(payload))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.message").value("Unable to process webhook"));

        var event = onlyLog();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).contains(
            "stage=ORDER_VERIFICATION", "eventId=" + EVENT_ID, "orderId=" + orderId,
            "paymentSessionId=cs_test_webhook", "Order amount mismatch",
            "field=amount", "expectedValue=24.91", "actualValue=24.90"
        );
        assertThat(event.getThrowableProxy().getCause().getClassName())
            .isEqualTo(OrderVerificationException.class.getName());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void invalidWebhookLogsOnlySafeRejectionDetails(boolean malformedJson) throws Exception {
        String privateData = "customer-private-data";
        var stripeEvent = SignedStripeEvent.checkout(EVENT_ID, EVENT_TYPE, orderId.toString(), 2490, "paid");
        stripeEvent.addProperty("private_data", privateData);
        String payload = malformedJson ? "{\"id\": \"" + privateData + "\",\n\"data\": " : stripeEvent.toString();
        String signature = SignedStripeEvent.signature(malformedJson ? payload : payload + " ");

        deliver(payload, signature)
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("Invalid Stripe webhook"));

        var event = onlyLog();
        assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
        assertThat(event.getFormattedMessage())
            .contains("Invalid Stripe webhook", malformedJson ? "JsonSyntaxException" : "SignatureVerificationException")
            .doesNotContain(privateData, signature);
        assertThat(event.getThrowableProxy()).isNull();
        assertThat(meterRegistry.get("stripe.webhook.signature.rejections").counter().count())
            .isEqualTo(malformedJson ? 0.0 : 1.0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sessionExtractionFailureKeepsContextAndGenericResponse(boolean incompatibleVersion) throws Exception {
        String privateEmail = "private-customer@example.test";
        var stripeEvent = SignedStripeEvent.checkout(EVENT_ID, EVENT_TYPE, orderId.toString(), 2490, "paid");
        var object = stripeEvent.getAsJsonObject("data").getAsJsonObject("object");
        if (incompatibleVersion) {
            stripeEvent.addProperty("api_version", "2017-01-27");
            object.addProperty("customer_email", privateEmail);
        } else {
            object.addProperty("object", "payment_intent");
            object.addProperty("receipt_email", privateEmail);
        }
        String payload = stripeEvent.toString();

        deliver(payload, SignedStripeEvent.signature(payload))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.message").value("Something went wrong"));

        var event = onlyLog();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).contains(
            "eventId=" + EVENT_ID, "eventType=" + EVENT_TYPE,
            incompatibleVersion ? "apiVersion=2017-01-27" : "actualObjectType=PaymentIntent"
        ).doesNotContain(privateEmail);
        assertThat(event.getThrowableProxy().getMessage()).doesNotContain(privateEmail);
        assertThat(event.getThrowableProxy().getCause()).isNull();
    }

    private ResultActions deliver(String payload, String signature) throws Exception {
        return mvc.perform(post("/api/v1/webhooks/stripe")
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload)
            .header("Stripe-Signature", signature));
    }

    private ILoggingEvent onlyLog() {
        assertThat(appender.list).hasSize(1);
        var event = appender.list.getFirst();
        assertThat(event.getLoggerName()).isEqualTo(ApiExceptionHandler.class.getName());
        return event;
    }
}
