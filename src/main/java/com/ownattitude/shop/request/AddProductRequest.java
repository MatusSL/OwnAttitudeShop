package com.ownattitude.shop.request;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductSize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class AddProductRequest {

    @NotBlank
    @Size(max = 200)
    private String name;

    @NotNull
    @PositiveOrZero
    private BigDecimal price;

    @NotNull
    private ProductSize size;

    @NotNull
    @PositiveOrZero
    private BigDecimal weight;

    @NotBlank
    private String description;

    @NotNull
    private ProductCategory category;

    @NotNull
    @PositiveOrZero
    private Integer stock;

    public Product toProduct() {
        Product product = new Product();
        product.setName(name);
        product.setPrice(price);
        product.setSize(size);
        product.setWeight(weight);
        product.setDescription(description);
        product.setCategory(category);
        product.setStock(stock);
        return product;
    }
}
