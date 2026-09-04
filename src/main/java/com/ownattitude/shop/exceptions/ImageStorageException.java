package com.ownattitude.shop.exceptions;

public class ImageStorageException extends RuntimeException {
    public ImageStorageException(String operation, String objectKey, Throwable cause) {
        super("Could not " + operation + " image object " + objectKey, cause);
    }
}
