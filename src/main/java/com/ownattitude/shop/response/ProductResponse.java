package com.ownattitude.shop.response;

import com.ownattitude.shop.dto.ProductWithCoversDto;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductResponse {
    private List<ProductWithCoversDto> content;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;
}
