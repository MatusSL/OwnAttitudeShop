package com.ownattitude.shop.request;

import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductSize;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class AddProductRequest {
    String name;
    BigDecimal price;
    ProductCategory category;
    ProductSize size;
    String description;
}
