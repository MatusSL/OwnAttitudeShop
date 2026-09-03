package com.ownattitude.shop.repository.storage;

public interface ImageStorageRepository {
    void save(String objectKey, byte[] content, String contentType);

    StoredImage get(String objectKey);

    void delete(String objectKey);

    record StoredImage(byte[] content, String contentType) {
    }
}
