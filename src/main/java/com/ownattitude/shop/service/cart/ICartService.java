package com.ownattitude.shop.service.cart;

import com.ownattitude.shop.dto.CartDto;
import com.ownattitude.shop.dto.CartItemDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.enums.CartStatus;

import java.util.List;
import java.util.UUID;

public interface ICartService {
    List<CartDto> getAllByUserId(UUID userId);

    Cart getByUserIdAndStatus(UUID userId, CartStatus cartStatus);

    CartItemDto addToCart(UUID userId, UUID productId, Integer quantity);

    void removeFromCart(UUID userId, UUID productId);

}
