package com.ownattitude.shop.service.cart;

import com.ownattitude.shop.dto.CartDto;
import com.ownattitude.shop.dto.CartItemDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.enums.CartStatus;

import java.util.List;
import java.util.UUID;

public interface ICartService {
    List<CartDto> getAllCartsByUserId(UUID userId);

    Cart getCartByUserIdAndStatus(UUID userId, CartStatus cartStatus);

    CartItemDto addToCart(UUID userId, UUID productId, Integer quantity);

    void checkoutCart(Cart cart);

    void restoreCart(Cart cart);

    Cart freezeForCheckout(UUID cartId);

    void removeFromCart(UUID userId, UUID productId);

}
