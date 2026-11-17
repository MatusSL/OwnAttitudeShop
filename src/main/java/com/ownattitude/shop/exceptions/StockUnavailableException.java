package com.ownattitude.shop.exceptions;

public class StockUnavailableException extends IllegalStateException {
    public StockUnavailableException(String message) {
        super(message);
    }
}
