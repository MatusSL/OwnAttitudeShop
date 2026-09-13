package com.ownattitude.shop.exceptions;

import lombok.Getter;

@Getter
public class CartException extends RuntimeException {
    private final String userId;
    private final String productId;

    public CartException(String message, String userId, String productId) {
        super(message);
        this.productId = productId;
        this.userId = userId;
    }
}
