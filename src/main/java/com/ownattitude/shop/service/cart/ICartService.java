package com.ownattitude.shop.service.cart;

import com.ownattitude.shop.dto.CartDto;
import com.ownattitude.shop.dto.CartItemDto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface ICartService {
    List<CartDto> getAllByUserId(UUID userId);

    CartItemDto addToCart(UUID userId, UUID productId, Integer quantity);

    void removeFromCart(UUID userId, UUID productId);

    BigDecimal calculateCartPrice(UUID userId);
}
