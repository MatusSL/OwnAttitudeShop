package com.ownattitude.shop.controller;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ownattitude.shop.enums.CheckoutStage;
import com.ownattitude.shop.exceptions.CheckoutException;
import com.stripe.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionHandlerTest {

    @Test
    void checkoutFailureLogsStageOrderIdAndBothFailuresOnce() {
        UUID orderId = UUID.randomUUID();
        var stripeFailure = new ApiException("Stripe unavailable", "req_test", "api_error", 503, null);
        var failure = new CheckoutException(
            "Failed to create checkout session", CheckoutStage.SESSION_CREATION, orderId, stripeFailure
        );
        failure.addSuppressed(new IllegalStateException("Stock restoration failed"));

        Logger logger = (Logger) LoggerFactory.getLogger(ApiExceptionHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            var response = new ApiExceptionHandler().handleCheckout(failure);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(response.getBody().getMessage()).isEqualTo("Unable to complete checkout");
            assertThat(appender.list).hasSize(1);
            var event = appender.list.getFirst();
            assertThat(event.getFormattedMessage()).contains(failure.getMessage());
            assertThat(event.getFormattedMessage()).contains("stage=" + CheckoutStage.SESSION_CREATION, "orderId=" + orderId);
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
}
