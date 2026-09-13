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
        log.atDebug()
                .addKeyValue("status", HttpStatus.NOT_FOUND.value())
                .addKeyValue("resourceType", exception.getResourceType())
                .addKeyValue("resourceId", exception.getResourceId())
                .log("Requested resource not found");

        return response(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler(ResourceAlreadyExists.class)
    ResponseEntity<ApiResponse> handleConflict(@NonNull ResourceAlreadyExists exception) {
        log.atInfo()
                .addKeyValue("status", HttpStatus.CONFLICT.value())
                .addKeyValue("resourceType", exception.getResourceType())
                .addKeyValue("resourceId", exception.getResourceId())
                .log("Requested resource already exists");

        return response(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(ImageStorageException.class)
    ResponseEntity<ApiResponse> handleStorageFailure(ImageStorageException exception) {
        log.atError()
                .addKeyValue("status", HttpStatus.BAD_GATEWAY.value())
                .setCause(exception)
                .log("Image storage operation failed");

        return response(HttpStatus.BAD_GATEWAY, "Image storage is temporarily unavailable");
    }


    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse> handleUnexpectedException(Exception exception) {
        log.atError()
                .addKeyValue("status", HttpStatus.INTERNAL_SERVER_ERROR.value())
                .setCause(exception)
                .log("Unexpected exception occurred while processing request");

        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong");
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ApiResponse> handleAuthentication(AuthenticationException exception) {
        log.atError()
                .addKeyValue("status", HttpStatus.UNAUTHORIZED.value())
                .setCause(exception)
                .log("Authentication failed, invalid email or password");

        return response(HttpStatus.UNAUTHORIZED, "Invalid email or password");
    }

    @ExceptionHandler(CartException.class)
    ResponseEntity<ApiResponse> handleCartException(CartException exception) {
        log.atDebug()
                .addKeyValue("status", HttpStatus.BAD_REQUEST.value())
                .addKeyValue("productId", exception.getProductId())
                .addKeyValue("userId", exception.getUserId())
                .setCause(exception)
                .log("Cart operation failed");

        return response(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    private @NonNull ResponseEntity<ApiResponse> response(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiResponse(status, null, message));
    }
}
