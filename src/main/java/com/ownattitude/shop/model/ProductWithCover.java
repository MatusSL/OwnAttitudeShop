package com.ownattitude.shop.model;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class ProductWithCover {
    private Product product;
    private ProductImage cover;
}
