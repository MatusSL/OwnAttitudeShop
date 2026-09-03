package com.ownattitude.shop.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class ProductWithCoverDto {
    ProductDto product;
    ProductImageResponse productImage;
}
