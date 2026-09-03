package com.ownattitude.shop.repository.storage;

public class ImageObjectNotFoundException extends RuntimeException {
    public ImageObjectNotFoundException(String objectKey, Throwable cause) {
        super("Image object " + objectKey + " was not found", cause);
    }
}
