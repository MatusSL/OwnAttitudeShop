package com.ownattitude.shop.controller;

import com.ownattitude.shop.dto.ProductImageResponse;
import com.ownattitude.shop.request.AddProductImageRequest;
import com.ownattitude.shop.response.ApiResponse;
import com.ownattitude.shop.service.image.IProductImageService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

@RequiredArgsConstructor
@RestController
@RequestMapping("${api.prefix}/products/{productId}/images")
public class ProductImageController {
    private final IProductImageService productImageService;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse> upload(
            @PathVariable UUID productId,
            @Valid @RequestPart("metadata") AddProductImageRequest metadata,
            @RequestPart("file") MultipartFile file
    ) {
        ProductImageResponse image = productImageService.upload(productId, metadata, file);
        image.setContentUrl(ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{imageId}/content")
                .buildAndExpand(image.getId())
                .toUriString());

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new ApiResponse(HttpStatus.CREATED, image, "success"));
    }

    @GetMapping("/{imageId}/content")
    public ResponseEntity<byte[]> getContent(
            @PathVariable UUID productId,
            @PathVariable UUID imageId
    ) {
        IProductImageService.ProductImageContent image = productImageService.getContent(productId, imageId);
        MediaType mediaType = MediaType.parseMediaType(image.contentType());

        return ResponseEntity.ok()
                .contentType(mediaType)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePublic())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(image.fileName(), StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .body(image.content());
    }

    @DeleteMapping("/{imageId}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID productId,
            @PathVariable UUID imageId
    ) {
        productImageService.delete(productId, imageId);
        return ResponseEntity.noContent().build();
    }
}
