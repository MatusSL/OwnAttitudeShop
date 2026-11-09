package com.ownattitude.shop.response;

import com.ownattitude.shop.dto.ProductDto;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class ProductResponse {
    private List<ProductDto> content;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;
}
