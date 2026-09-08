package com.ownattitude.shop.service.image;

import com.ownattitude.shop.dto.ProductImageResponse;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.exceptions.ImageObjectNotFoundException;
import com.ownattitude.shop.exceptions.ResourceAlreadyExists;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.repository.ProductImageRepository;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.repository.storage.ImageStorageRepository;
import com.ownattitude.shop.request.AddProductImageRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProductImageService implements IProductImageService {
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "image/jpeg",
            "image/png",
            "image/webp",
            "image/avif"
    );

    private final ProductImageRepository productImageRepository;
    private final ProductRepository productRepository;
    private final ImageStorageRepository imageStorageRepository;

    @Override
    @Transactional
    public ProductImageResponse upload(
            UUID productId,
            AddProductImageRequest request,
            MultipartFile file
    ) throws ResourceAlreadyExists, ResourceNotFoundException {
        log.info("Attempting to upload products image with id: {}", productId);

        validate(file);
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Product not found",
                        "image",
                        productId.toString()
                ));

        if (request.getType() == ProductImageType.COVER
                && productImageRepository.existsByProductIdAndType(productId, ProductImageType.COVER)) {
            throw new ResourceAlreadyExists(
                    "Product already has a cover image",
                    "image",
                    productId.toString()
            );
        }

        ProductImage image = new ProductImage();
        image.setProduct(product);
        image.setType(request.getType());
        image.setFileName(safeFileName(file));
        image.setFileType(file.getContentType());
        image.setAltText(request.getAltText());
        image.setSortOrder(request.getSortOrder());
        image = productImageRepository.saveAndFlush(image);

        try {
            imageStorageRepository.save(objectKey(productId, image.getId()), file.getBytes(), image.getFileType());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read uploaded image", e);
        }

        log.info("Product image with id {} successfully uploaded", image.getId());
        return toResponse(image);
    }

    @Override
    @Transactional(readOnly = true)
    public ProductImageContent getContent(UUID productId, UUID imageId) throws ResourceNotFoundException {
        ProductImage image = findImage(productId, imageId);
        try {
            ImageStorageRepository.StoredImage storedImage = imageStorageRepository.get(objectKey(productId, imageId));
            String contentType = storedImage.contentType() == null ? image.getFileType() : storedImage.contentType();
            return new ProductImageContent(storedImage.content(), contentType, image.getFileName());
        } catch (ImageObjectNotFoundException e) {
            throw new ResourceNotFoundException(
                    "Content for image not found",
                    "image",
                    imageId.toString()
            );
        }
    }

    @Override
    @Transactional
    public void delete(UUID productId, UUID imageId) {
        log.info("Attempting to delete image with id: {}", imageId);

        ProductImage image = findImage(productId, imageId);
        imageStorageRepository.delete(objectKey(productId, imageId));
        productImageRepository.delete(image);
        log.info("Product image with id {} successfully deleted", imageId);
    }

    private ProductImage findImage(UUID productId, UUID imageId) throws ResourceNotFoundException, ResponseStatusException {
        return productImageRepository.findByIdAndProductId(imageId, productId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Image not found",
                        "image",
                        imageId.toString()
                ));
    }

    private void validate(MultipartFile file) {
        if (file.isEmpty()) {
            log.warn("Failed to validate because its empty, file: {}", file);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image file must not be empty");
        }
        if (!ALLOWED_CONTENT_TYPES.contains(file.getContentType())) {
            log.warn("Failed to validate because it is not a valid content type: {}", file.getContentType());
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported image content type " + file.getContentType());
        }
    }

    private String safeFileName(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank()) {
            return "image";
        }
        String normalized = name.replace('\\', '/');
        String safeName = normalized.substring(normalized.lastIndexOf('/') + 1);
        return safeName.length() <= 255 ? safeName : safeName.substring(safeName.length() - 255);
    }

    private String objectKey(UUID productId, UUID imageId) {
        return "products/" + productId + "/images/" + imageId;
    }

    private ProductImageResponse toResponse(ProductImage image) {
        return new ProductImageResponse(
                image.getId(),
                image.getFileName(),
                image.getFileType(),
                image.getType(),
                image.getAltText(),
                image.getSortOrder(),
                null
        );
    }
}
