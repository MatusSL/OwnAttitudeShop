package com.ownattitude.shop.controller;

import com.google.gson.JsonParseException;
import com.ownattitude.shop.exceptions.*;
import com.ownattitude.shop.response.ApiResponse;
import com.stripe.exception.SignatureVerificationException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {
    private final Optional<Counter> stripeSignatureRejections;

    public ApiExceptionHandler(Optional<MeterRegistry> meterRegistry) {
        stripeSignatureRejections = meterRegistry.map(registry ->
            registry.counter("stripe.webhook.signature.rejections"));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ApiResponse> handleInvalidBody(Exception exception) {
        return response(HttpStatus.BAD_REQUEST, "Invalid request body");
    }

    @ExceptionHandler(StockUnavailableException.class)
    ResponseEntity<ApiResponse> handleUnavailableStock(StockUnavailableException exception) {
        log.debug(
            "Stock unavailable, status={} reason={}",
            HttpStatus.CONFLICT.value(),
            exception.getMessage()
        );

        return response(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(CheckoutException.class)
    ResponseEntity<ApiResponse> handleCheckout(CheckoutException exception) {
        log.error(
            "Checkout failed, status={} stage={} orderId={} paymentSessionId={} reason={}",
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            exception.getStage(), exception.getOrderId(), exception.getPaymentSessionId(),
            exception.getMessage(), exception
        );
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Unable to complete checkout");
    }

    @ExceptionHandler(WebhookException.class)
    ResponseEntity<ApiResponse> handleWebhook(WebhookException exception) {
        if (exception.getCause() instanceof OrderVerificationException verification) {
            log.error(
                "Webhook failed, status={} stage={} eventId={} orderId={} paymentSessionId={} "
                    + "reason={} field={} expectedValue={} actualValue={}",
                HttpStatus.INTERNAL_SERVER_ERROR.value(),
                exception.getStage(), exception.getEventId(), exception.getOrderId(), exception.getPaymentSessionId(),
                verification.getReason(),
                verification.getField(), verification.getExpectedValue(), verification.getActualValue(), exception
            );
        } else {
            log.error(
                "Webhook failed, status={} stage={} eventId={} orderId={} paymentSessionId={} reason={}",
                HttpStatus.INTERNAL_SERVER_ERROR.value(),
                exception.getStage(), exception.getEventId(), exception.getOrderId(), exception.getPaymentSessionId(),
                exception.getMessage(), exception
            );
        }
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Unable to process webhook");
    }

    @ExceptionHandler(WebhookSessionException.class)
    ResponseEntity<ApiResponse> handleWebhookSession(WebhookSessionException exception) {
        log.error(
            "Webhook session extraction failed, status={} eventId={} eventType={} "
                + "apiVersion={} actualObjectType={} reason={}",
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            exception.getEventId(), exception.getEventType(),
            exception.getApiVersion(), exception.getActualObjectType(), exception.getMessage(), exception
        );
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong");
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    ResponseEntity<ApiResponse> handleNotFound(@NonNull ResourceNotFoundException exception) {
        log.debug(
            "Requested resource not found, status={} type={} id={}",
            HttpStatus.NOT_FOUND.value(),
            exception.getResourceType(),
            exception.getResourceId()
        );

        return response(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler(ResourceAlreadyExists.class)
    ResponseEntity<ApiResponse> handleConflict(@NonNull ResourceAlreadyExists exception) {
        log.info(
            "Requested resource already exists, status={} type={} id={}",
            HttpStatus.CONFLICT.value(),
            exception.getResourceType(),
            exception.getResourceId()
        );

        return response(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(ImageStorageException.class)
    ResponseEntity<ApiResponse> handleStorageFailure(ImageStorageException exception) {
        log.error(
            "Image storage operation failed, status={}",
            HttpStatus.BAD_GATEWAY.value(),
            exception
        );
        return response(HttpStatus.BAD_GATEWAY, "Image storage is temporarily unavailable");
    }


    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse> handleUnexpected(Exception exception) {
        if (exception instanceof ErrorResponse errorResponse) {
            HttpStatusCode status = errorResponse.getStatusCode();

            log.debug(
                "Request rejected by Spring MVC, status={} type={}",
                status.value(), exception.getClass().getSimpleName()
            );
            return ResponseEntity.status(status)
                .body(new ApiResponse(
                    null,
                    HttpStatus.valueOf(status.value()).getReasonPhrase())
                );
        }

        log.error(
            "Unexpected exception occurred while processing request, status={}",
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            exception
        );
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong");
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ApiResponse> handleAuthentication(AuthenticationException exception) {
        log.debug(
            "Authentication rejected, status={} causeType={}",
            HttpStatus.UNAUTHORIZED.value(),
            exception.getClass().getSimpleName()
        );

        return response(HttpStatus.UNAUTHORIZED, "Invalid email or password");
    }

    @ExceptionHandler(InternalAuthenticationServiceException.class)
    ResponseEntity<ApiResponse> handleInternalAuthService(InternalAuthenticationServiceException e) {
        log.error("Authentication service failed, causeType={}", e.getClass().getSimpleName(), e);
        return response(HttpStatus.SERVICE_UNAVAILABLE, "Something went wrong, try again later");
    }

    @ExceptionHandler(CartException.class)
    ResponseEntity<ApiResponse> handleCart(CartException exception) {
        log.debug(
            "Cart operation rejected, status={} cartId={} productId={} userId={} "
                + "requestedQuantity={} availableStock={} reason={}",
            HttpStatus.BAD_REQUEST.value(),
            exception.getCartId(), exception.getProductId(), exception.getUserId(),
            exception.getRequestedQuantity(), exception.getAvailableStock(), exception.getMessage()
        );

        return response(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiResponse> handleResponseStatus(ResponseStatusException exception) {
        if (exception.getStatusCode().is5xxServerError()) {
            log.error("Request failed, status={}", exception.getStatusCode().value(), exception);
        } else {
            String reason = exception.getReason();
            Throwable cause = exception.getCause();
            if (cause instanceof SignatureVerificationException) {
                stripeSignatureRejections.ifPresent(Counter::increment);
            }
            log.debug(
                "Request rejected, status={} reason={} causeType={}",
                exception.getStatusCode().value(),
                reason == null ? null : reason.replace('\r', ' ').replace('\n', ' '),
                cause == null ? null : cause.getClass().getSimpleName()
            );
        }

        return ResponseEntity.status(exception.getStatusCode())
            .body(new ApiResponse(null, exception.getReason()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        return response(HttpStatus.BAD_REQUEST, "Invalid value for parameter: " + exception.getName());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ApiResponse> handleMissingRequestHeader(MissingRequestHeaderException exception) {
        return response(HttpStatus.BAD_REQUEST, "Missing request headers: " + exception.getHeaderName());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException exception) {
        return response(HttpStatus.METHOD_NOT_ALLOWED, exception.getMessage());
    }

    @ExceptionHandler(JsonParseException.class)
    ResponseEntity<ApiResponse> handleJsonSyntax(JsonParseException exception) {
        return response(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(OrderVerificationException.class)
    ResponseEntity<ApiResponse> handleOrderVerification(OrderVerificationException e) {
        log.debug(
            "Order verification failed, status={} reason={} field={} expectedValue={} actualValue={}",
            HttpStatus.CONFLICT.value(),
            e.getReason(), e.getField(), e.getExpectedValue(), e.getActualValue()
        );

        return response(HttpStatus.CONFLICT, e.getMessage());
    }


    private @NonNull ResponseEntity<ApiResponse> response(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiResponse(null, message));
    }
}
