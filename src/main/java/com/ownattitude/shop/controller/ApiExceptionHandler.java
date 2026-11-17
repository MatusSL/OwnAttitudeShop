package com.ownattitude.shop.controller;

import com.google.gson.JsonParseException;
import com.ownattitude.shop.exceptions.*;
import com.ownattitude.shop.response.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ApiResponse> handleInvalidBody(Exception exception) {
        return response(HttpStatus.BAD_REQUEST, "Invalid request body");
    }

    @ExceptionHandler(StockUnavailableException.class)
    ResponseEntity<ApiResponse> handleUnavailableStock(StockUnavailableException exception) {
        return response(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(CheckoutException.class)
    ResponseEntity<ApiResponse> handleCheckout(CheckoutException exception) {
        log.error(
            "Checkout failed, stage={} orderId={} paymentSessionId={} reason={}",
            exception.getStage(), exception.getOrderId(), exception.getPaymentSessionId(),
            exception.getMessage(), exception
        );
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Unable to complete checkout");
    }

    @ExceptionHandler(WebhookException.class)
    ResponseEntity<ApiResponse> handleWebhook(WebhookException exception) {
        log.error(
            "Webhook failed, stage={} eventId={} orderId={} paymentSessionId={} reason={}",
            exception.getStage(), exception.getEventId(), exception.getOrderId(),
            exception.getPaymentSessionId(), exception.getMessage(), exception
        );
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Unable to process webhook");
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
        log.error(
            "Unexpected exception occurred while processing request, status={}",
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            exception
        );

        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong");
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ApiResponse> handleAuthentication(AuthenticationException exception) {
        log.error(
            "Authentication failed, invalid email or password, status={}",
            HttpStatus.UNAUTHORIZED.value(),
            exception
        );

        return response(HttpStatus.UNAUTHORIZED, "Invalid email or password");
    }

    @ExceptionHandler(CartException.class)
    ResponseEntity<ApiResponse> handleCart(CartException exception) {
        log.debug(
            "Cart operation failed, status={} productId={} userId={}",
            HttpStatus.BAD_REQUEST.value(),
            exception.getProductId(),
            exception.getUserId(),
            exception
        );

        return response(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiResponse> handleResponseStatus(ResponseStatusException exception) {
        log.debug(
            "Response Status Exception occurred status={}, message={}",
            exception.getStatusCode(),
            exception.getReason()
        );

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
            "Order verification failed, reason={}, field={}, expectedValue={}, actualValue={}",
            e.getReason(), e.getField(), e.getExpectedValue(), e.getActualValue()
        );

        return response(HttpStatus.CONFLICT, e.getMessage());
    }


    private @NonNull ResponseEntity<ApiResponse> response(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiResponse(null, message));
    }
}
