package com.ownattitude.shop.service.image;

import com.ownattitude.shop.dto.ProductImageDto;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.exceptions.ResourceAlreadyExists;
import com.ownattitude.shop.repository.ProductImageRepository;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.repository.storage.ImageStorageRepository;
import com.ownattitude.shop.request.AddProductImageRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProductImageServiceTests {

    @Mock
    private ProductImageRepository productImageRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ImageStorageRepository imageStorageRepository;

    private ProductImageService service;

    @BeforeEach
    void setUp() {
        service = new ProductImageService(
            productImageRepository,
            productRepository,
            imageStorageRepository
        );
    }

    @ParameterizedTest
    @EnumSource(ProductImageType.class)
    void uploadsImageUsingDeterministicObjectKeyAndPersistsMetadata(ProductImageType type) {
        UUID productId = UUID.randomUUID();
        UUID imageId = UUID.randomUUID();
        Product product = Product.builder()
            .id(productId)
            .build();
        AddProductImageRequest metadata = metadata(
            type,
            "Front view",
            0
        );
        var file = new MockMultipartFile(
            "file",
            "../front.webp",
            "image/webp",
            new byte[]{1, 2, 3}
        );

        when(productRepository.findById(productId)).thenReturn(
            Optional.of(product)
        );
        when(
            productImageRepository.saveAndFlush(any(ProductImage.class))
        ).thenAnswer(invocation -> {
            ProductImage image = invocation.getArgument(0);
            image.setId(imageId);
            return image;
        });

        ProductImageDto response = service.upload(
            productId,
            metadata,
            file
        );

        ArgumentCaptor<ProductImage> imageCaptor = ArgumentCaptor.forClass(
            ProductImage.class
        );
        verify(productImageRepository).saveAndFlush(imageCaptor.capture());
        ProductImage saved = imageCaptor.getValue();
        assertThat(saved.getProduct()).isSameAs(product);
        assertThat(saved.getFileName()).isEqualTo("front.webp");
        assertThat(saved.getFileType()).isEqualTo("image/webp");
        assertThat(saved.getType()).isEqualTo(type);
        assertThat(saved.getAltText()).isEqualTo("Front view");
        if (type == ProductImageType.GALLERY) {
            verify(productImageRepository, never()).existsByProductIdAndType(any(), any());
        } else {
            verify(productImageRepository).existsByProductIdAndType(productId, type);
        }
        verify(imageStorageRepository).save(
            "products/" + productId + "/images/" + imageId,
            new byte[]{1, 2, 3},
            "image/webp"
        );
        assertThat(response.getId()).isEqualTo(imageId);
    }

    @Test
    void rejectsUnsupportedContentBeforeWritingAnything() {
        UUID productId = UUID.randomUUID();
        var file = new MockMultipartFile(
            "file",
            "payload.txt",
            "text/plain",
            new byte[]{1}
        );

        assertThatThrownBy(() ->
            service.upload(
                productId,
                metadata(ProductImageType.GALLERY, "", 0),
                file
            )
        )
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("415 UNSUPPORTED_MEDIA_TYPE");

        verify(productRepository, never()).findById(any());
        verify(imageStorageRepository, never()).save(any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = ProductImageType.class, names = {"FRONT_COVER", "BACK_COVER"})
    void rejectsASecondCoverOfTheSameTypeBeforeUploadingIt(ProductImageType type) {
        UUID productId = UUID.randomUUID();
        Product product = Product.builder()
            .id(productId)
            .build();
        var file = new MockMultipartFile(
            "file",
            "cover.jpg",
            "image/jpeg",
            new byte[]{1}
        );
        when(productRepository.findById(productId)).thenReturn(
            Optional.of(product)
        );
        when(
            productImageRepository.existsByProductIdAndType(
                productId,
                type
            )
        ).thenReturn(true);

        assertThatThrownBy(() ->
            service.upload(
                productId,
                metadata(type, "Cover", 0),
                file
            )
        ).isInstanceOf(ResourceAlreadyExists.class);

        verify(productImageRepository, never()).saveAndFlush(any());
        verify(imageStorageRepository, never()).save(any(), any(), any());
    }

    @Test
    void fetchesImageContentFromObjectStorage() {
        UUID productId = UUID.randomUUID();
        UUID imageId = UUID.randomUUID();
        ProductImage image = image(productId, imageId);
        when(
            productImageRepository.findByIdAndProductId(imageId, productId)
        ).thenReturn(Optional.of(image));
        when(
            imageStorageRepository.get(
                "products/" + productId + "/images/" + imageId
            )
        ).thenReturn(
            new ImageStorageRepository.StoredImage(
                new byte[]{4, 5},
                "image/webp"
            )
        );

        IProductImageService.ProductImageContent content = service.getContent(
            productId,
            imageId
        );

        assertThat(content.content()).containsExactly(4, 5);
        assertThat(content.contentType()).isEqualTo("image/webp");
        assertThat(content.fileName()).isEqualTo("cover.jpg");
    }

    @Test
    void deletesBothStoredContentAndMetadata() {
        UUID productId = UUID.randomUUID();
        UUID imageId = UUID.randomUUID();
        ProductImage image = image(productId, imageId);
        when(
            productImageRepository.findByIdAndProductId(imageId, productId)
        ).thenReturn(Optional.of(image));

        service.delete(productId, imageId);

        verify(imageStorageRepository).delete(
            "products/" + productId + "/images/" + imageId
        );
        verify(productImageRepository).delete(image);
    }

    private AddProductImageRequest metadata(
        ProductImageType type,
        String altText,
        int sortOrder
    ) {
        AddProductImageRequest request = new AddProductImageRequest();
        request.setType(type);
        request.setAltText(altText);
        request.setSortOrder(sortOrder);
        return request;
    }

    private ProductImage image(UUID productId, UUID imageId) {
        Product product = Product.builder()
            .id(productId)
            .build();
        ProductImage image = ProductImage.builder()
            .id(imageId)
            .product(product)
            .fileName("cover.jpg")
            .fileType("image/jpeg")
            .build();
        return image;
    }
}
