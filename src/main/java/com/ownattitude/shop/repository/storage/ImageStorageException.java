package com.ownattitude.shop.repository.storage;

public class ImageStorageException extends RuntimeException {
    public ImageStorageException(String operation, String objectKey, Throwable cause) {
        super("Could not " + operation + " image object " + objectKey, cause);
    }
}
