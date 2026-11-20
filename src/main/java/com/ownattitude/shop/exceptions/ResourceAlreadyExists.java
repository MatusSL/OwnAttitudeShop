package com.ownattitude.shop.exceptions;

import lombok.Getter;

@Getter
public class ResourceAlreadyExists extends RuntimeException {
    private final String resourceType;
    private final String resourceId;

    public ResourceAlreadyExists(String message, String type, String id) {
        this(message, type, id, null);
    }

    public ResourceAlreadyExists(String message, String type, String id, Throwable cause) {
        super(message, cause);
        this.resourceType = type;
        this.resourceId = id;
    }
}
