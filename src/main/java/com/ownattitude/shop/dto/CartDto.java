package com.ownattitude.shop.dto;

import com.ownattitude.shop.enums.CartStatus;
import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.UUID;

@Builder
@Data
public class CartDto {
    private UUID id;
    private List<CartItemDto> items;
    private CartStatus status;
}
