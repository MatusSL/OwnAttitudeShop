package com.ownattitude.shop.controller;

import com.ownattitude.shop.exceptions.CartException;
import com.ownattitude.shop.exceptions.ImageStorageException;
import com.ownattitude.shop.exceptions.ResourceAlreadyExists;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.response.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {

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
    ResponseEntity<ApiResponse> handleUnexpectedException(Exception exception) {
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
    ResponseEntity<ApiResponse> handleCartException(CartException exception) {
        log.debug(
                "Cart operation failed, status={} productId={} userId={}",
                HttpStatus.BAD_REQUEST.value(),
                exception.getProductId(),
                exception.getUserId(),
                exception
        );

        return response(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    private @NonNull ResponseEntity<ApiResponse> response(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiResponse(status, null, message));
    }
}
