package com.ownattitude.shop.dto;

import com.ownattitude.shop.enums.ProductImageType;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.UUID;

@Data
@AllArgsConstructor
public class ProductImageResponse {
    private UUID id;
    private String fileName;
    private String fileType;
    private ProductImageType type;
    private String altText;
    private Integer sortOrder;
    private String contentUrl;
}
