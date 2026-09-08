package com.ownattitude.shop.exceptions;

import lombok.Getter;

@Getter
public class ResourceNotFoundException extends RuntimeException {
    private final String resourceType;
    private final String resourceId;

    public ResourceNotFoundException(String message, String type, String id) {
        super(message);
        this.resourceType = type;
        this.resourceId = id;
    }
}
