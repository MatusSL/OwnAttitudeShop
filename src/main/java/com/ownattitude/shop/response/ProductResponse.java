package com.ownattitude.shop.response;

import com.ownattitude.shop.dto.ProductWithCoverDto;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class ProductResponse {
    private List<ProductWithCoverDto> content;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;
}
