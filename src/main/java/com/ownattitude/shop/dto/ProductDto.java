package com.ownattitude.shop.dto;

import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductSize;
import lombok.Builder;
import lombok.Data;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductDto {
    private UUID id;
    private List<ProductImageDto> images = new ArrayList<>();
    private String name;
    private BigDecimal price;
    private ProductSize size;
    private BigDecimal weight;
    private Integer stock;
    private String description;
    private ProductCategory category;
}
