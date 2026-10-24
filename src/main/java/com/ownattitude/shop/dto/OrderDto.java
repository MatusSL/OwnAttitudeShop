package com.ownattitude.shop.dto;

import com.ownattitude.shop.enums.OrderStatus;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Data
@Builder
public class OrderDto {
    private UUID id;
    private String userDisplayName;
    private List<OrderItemDto> items;
    private OrderStatus status;
    private BigDecimal total;
    private String currency;
}
