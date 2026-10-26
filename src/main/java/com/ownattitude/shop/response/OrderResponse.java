package com.ownattitude.shop.response;

import com.ownattitude.shop.dto.OrderDto;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class OrderResponse {
    private List<OrderDto> content;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;
}
