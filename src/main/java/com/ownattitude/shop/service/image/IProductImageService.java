package com.ownattitude.shop.service.image;

import com.ownattitude.shop.dto.ProductImageDto;
import com.ownattitude.shop.request.AddProductImageRequest;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

public interface IProductImageService {
    ProductImageDto upload(UUID productId, AddProductImageRequest request, MultipartFile file);

    ProductImageContent getContent(UUID productId, UUID imageId);

    void delete(UUID productId, UUID imageId);

    record ProductImageContent(byte[] content, String contentType, String fileName) {
    }
}
