package com.ownattitude.shop.controller;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ownattitude.shop.enums.CheckoutStage;
import com.ownattitude.shop.enums.WebhookStage;
import com.ownattitude.shop.exceptions.CheckoutException;
import com.ownattitude.shop.exceptions.WebhookException;
import com.stripe.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionHandlerTest {

    @Test
    void checkoutFailureLogsStageOrderIdAndBothFailuresOnce() {
        UUID orderId = UUID.randomUUID();
        var stripeFailure = new ApiException("Stripe unavailable", "req_test", "api_error", 503, null);
        var failure = new CheckoutException(
            "Failed to attach checkout session", CheckoutStage.SESSION_ATTACHMENT, orderId,
            "cs_test_saved", stripeFailure
        );
        failure.addSuppressed(new IllegalStateException("Stock restoration failed"));

        Logger logger = (Logger) LoggerFactory.getLogger(ApiExceptionHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            var response = new ApiExceptionHandler(Optional.empty()).handleCheckout(failure);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(response.getBody().getMessage()).isEqualTo("Unable to complete checkout");
            assertThat(appender.list).hasSize(1);
            var event = appender.list.getFirst();
            assertThat(event.getFormattedMessage()).contains(failure.getMessage());
            assertThat(event.getFormattedMessage()).contains("stage=" + CheckoutStage.SESSION_ATTACHMENT,
                "orderId=" + orderId, "paymentSessionId=cs_test_saved");
            assertThat(event.getThrowableProxy().getCause().getClassName())
                .isEqualTo(ApiException.class.getName());
            assertThat(event.getThrowableProxy().getSuppressed()).hasSize(1);
            assertThat(event.getThrowableProxy().getSuppressed()[0].getMessage())
                .isEqualTo("Stock restoration failed");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void webhookFailureLogsContextAndReturnsRetryableResponse() {
        UUID orderId = UUID.randomUUID();
        var failure = new WebhookException("Failed to apply checkout", WebhookStage.CHECKOUT_APPLICATION,
            orderId, "evt_test_failure", "cs_test_failure", new IllegalStateException("Database update failed"));
        Logger logger = (Logger) LoggerFactory.getLogger(ApiExceptionHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            var response = new ApiExceptionHandler(Optional.empty()).handleWebhook(failure);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(response.getBody().getMessage()).isEqualTo("Unable to process webhook");
            assertThat(appender.list).hasSize(1);
            var event = appender.list.getFirst();
            assertThat(event.getFormattedMessage()).contains("stage=CHECKOUT_APPLICATION",
                "orderId=" + orderId, "eventId=evt_test_failure", "paymentSessionId=cs_test_failure");
            assertThat(event.getThrowableProxy().getCause().getMessage()).isEqualTo("Database update failed");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
