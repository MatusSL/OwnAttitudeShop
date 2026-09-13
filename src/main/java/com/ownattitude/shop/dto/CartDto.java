package com.ownattitude.shop.dto;

import com.ownattitude.shop.enums.CartStatus;
import lombok.Data;

import java.util.List;
import java.util.UUID;

@Data
public class CartDto {
    private UUID id;
    private List<CartItemDto> items;
    private CartStatus status;
}
