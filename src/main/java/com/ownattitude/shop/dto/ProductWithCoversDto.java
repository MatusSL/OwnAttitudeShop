package com.ownattitude.shop.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Builder
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProductWithCoversDto {
    ProductDto product;
    ProductImageDto frontImageDto;
    ProductImageDto backImageDto;
}
