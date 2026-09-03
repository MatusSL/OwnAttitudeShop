package com.ownattitude.shop.controller;

import com.ownattitude.shop.exceptions.ResourceAlreadyExists;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.repository.storage.ImageStorageException;
import com.ownattitude.shop.response.ApiResponse;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    ResponseEntity<ApiResponse> handleNotFound(@NonNull ResourceNotFoundException exception) {
        return response(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler(ResourceAlreadyExists.class)
    ResponseEntity<ApiResponse> handleConflict(@NonNull ResourceAlreadyExists exception) {
        return response(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(ImageStorageException.class)
    ResponseEntity<ApiResponse> handleStorageFailure(ImageStorageException exception) {
        return response(HttpStatus.BAD_GATEWAY, "Image storage is temporarily unavailable");
    }

    private @NonNull ResponseEntity<ApiResponse> response(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiResponse(status, null, message));
    }
}
