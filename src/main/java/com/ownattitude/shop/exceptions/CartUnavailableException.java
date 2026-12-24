package com.ownattitude.shop.exceptions;

public class CartUnavailableException extends IllegalStateException {
    public CartUnavailableException(String message) {
        super(message);
    }
}
