package com.ownattitude.shop.repository.storage;

import com.ownattitude.shop.config.S3StorageProperties;
import com.ownattitude.shop.exceptions.ImageObjectNotFoundException;
import com.ownattitude.shop.exceptions.ImageStorageException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Repository
@RequiredArgsConstructor
public class S3ImageStorageRepository implements ImageStorageRepository {
    private final S3Client s3Client;
    private final S3StorageProperties properties;

    @Override
    public void save(String objectKey, byte[] content, String contentType) throws ImageStorageException {
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(properties.getBucket())
                    .key(objectKey)
                    .contentType(contentType)
                    .build();

            s3Client.putObject(request, RequestBody.fromBytes(content));
        } catch (SdkException e) {
            throw new ImageStorageException("store", objectKey, e);
        }
    }

    @Override
    public StoredImage get(String objectKey) throws ImageStorageException, ImageObjectNotFoundException {
        try {
            var response = s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(properties.getBucket())
                    .key(objectKey)
                    .build());
            return new StoredImage(response.asByteArray(), response.response().contentType());
        } catch (NoSuchKeyException e) {
            throw new ImageObjectNotFoundException(objectKey, e);
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new ImageObjectNotFoundException(objectKey, e);
            }
            throw new ImageStorageException("read", objectKey, e);
        } catch (SdkException e) {
            throw new ImageStorageException("read", objectKey, e);
        }
    }

    @Override
    public void delete(String objectKey) throws ImageStorageException {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(properties.getBucket())
                    .key(objectKey)
                    .build());
        } catch (SdkException e) {
            throw new ImageStorageException("delete", objectKey, e);
        }
    }
}
