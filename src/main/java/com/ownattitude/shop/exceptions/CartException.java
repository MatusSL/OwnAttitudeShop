package com.ownattitude.shop.exceptions;

import lombok.Getter;

import java.util.UUID;

@Getter
public class CartException extends RuntimeException {
    private final String userId;
    private final String productId;
    private final UUID cartId;
    private final Integer requestedQuantity;
    private final Integer availableStock;

    public CartException(String message, String userId, String productId) {
        this(message, userId, productId, null, null, null);
    }

    public CartException(String message, String userId, String productId, UUID cartId,
                         Integer requestedQuantity, Integer availableStock) {
        super(message);
        this.productId = productId;
        this.userId = userId;
        this.cartId = cartId;
        this.requestedQuantity = requestedQuantity;
        this.availableStock = availableStock;
    }
}
