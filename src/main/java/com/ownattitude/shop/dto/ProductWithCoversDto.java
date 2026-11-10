package com.ownattitude.shop.dto;

import lombok.Builder;
import lombok.Data;

@Builder
@Data
public class ProductWithCoversDto {
    ProductDto product;
    ProductImageDto frontImageDto;
    ProductImageDto backImageDto;
}
