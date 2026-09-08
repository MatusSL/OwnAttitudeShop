package com.ownattitude.shop.request;

import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductSize;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class UpdateProductRequest {

    @Size(max = 200)
    @Pattern(regexp = "(?s).*\\S.*", message = "Name must not be blank")
    private String name;

    @PositiveOrZero
    private BigDecimal price;

    private ProductSize size;

    @PositiveOrZero
    private BigDecimal weight;

    @Pattern(regexp = "(?s).*\\S.*", message = "Description must not be blank")
    private String description;

    private ProductCategory category;

    @PositiveOrZero
    private Integer stock;
}
