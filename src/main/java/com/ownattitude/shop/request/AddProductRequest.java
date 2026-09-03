package com.ownattitude.shop.request;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductSize;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class AddProductRequest {
    private String name;
    private BigDecimal price;
    private ProductSize size;
    private BigDecimal weight;
    private String description;
    private ProductCategory category;
    private Integer stock;

    public Product toProduct() {
        Product product = new Product();
        product.setName(name);
        product.setPrice(price);
        product.setSize(size);
        product.setWeight(weight);
        product.setDescription(description);
        product.setCategory(category);
        product.setSize(size);
        product.setStock(stock);
        return product;
    }
}
