package com.ownattitude.shop.model;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import lombok.Builder;
import lombok.Data;

@Builder
@Data
public class ProductWithCovers {
    private Product product;
    private ProductImage frontCover;
    private ProductImage backCover;
}
