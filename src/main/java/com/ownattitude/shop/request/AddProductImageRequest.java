package com.ownattitude.shop.request;

import com.ownattitude.shop.enums.ProductImageType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AddProductImageRequest {
    @NotNull
    private ProductImageType type;

    @NotBlank
    @Size(min = 1, max = 255)
    private String altText;

    @NotNull
    @PositiveOrZero
    private Integer sortOrder = 0;
}
