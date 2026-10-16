package com.ownattitude.shop.repository.storage;

import com.ownattitude.shop.properties.S3StorageProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class S3ImageStorageRepositoryTests {
    @Mock
    private S3Client s3Client;

    private S3ImageStorageRepository repository;

    @BeforeEach
    void setUp() {
        var properties = new S3StorageProperties(
                "product-images",
                "us-east-1",
                URI.create("http://localhost:9000"),
                "access",
                "secret",
                true
        );
        repository = new S3ImageStorageRepository(s3Client, properties);
    }

    @Test
    void savesContentInConfiguredBucket() {
        repository.save("products/one/images/two", new byte[]{1, 2}, "image/webp");

        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(request.capture(), any(RequestBody.class));
        assertThat(request.getValue().bucket()).isEqualTo("product-images");
        assertThat(request.getValue().key()).isEqualTo("products/one/images/two");
        assertThat(request.getValue().contentType()).isEqualTo("image/webp");
    }

    @Test
    void retrievesContentAndItsMediaType() {
        GetObjectResponse response = GetObjectResponse.builder().contentType("image/png").build();
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(response, new byte[]{3, 4}));

        ImageStorageRepository.StoredImage image = repository.get("products/one/images/two");

        assertThat(image.content()).containsExactly(3, 4);
        assertThat(image.contentType()).isEqualTo("image/png");
    }

    @Test
    void deletesContentFromConfiguredBucket() {
        repository.delete("products/one/images/two");

        ArgumentCaptor<DeleteObjectRequest> request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3Client).deleteObject(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo("product-images");
        assertThat(request.getValue().key()).isEqualTo("products/one/images/two");
    }
}
