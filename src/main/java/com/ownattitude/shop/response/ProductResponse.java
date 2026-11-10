package com.ownattitude.shop.response;

import com.ownattitude.shop.dto.ProductWithCoversDto;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class ProductResponse {
    private List<ProductWithCoversDto> content;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;
}
