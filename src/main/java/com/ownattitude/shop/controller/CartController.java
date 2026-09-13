package com.ownattitude.shop.controller;

import com.ownattitude.shop.dto.CartDto;
import com.ownattitude.shop.dto.CartItemDto;
import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.request.AddToCartRequest;
import com.ownattitude.shop.response.ApiResponse;
import com.ownattitude.shop.service.cart.ICartService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RequiredArgsConstructor
@RestController
@RequestMapping("${api.prefix}/cart")
public class CartController {
    private final ICartService cartService;

    @GetMapping("/")
    public ResponseEntity<ApiResponse> getCarts(@AuthenticationPrincipal User user) {
        List<CartDto> carts = cartService.getAllByUserId(user.getId());
        return ResponseEntity.ok(new ApiResponse(HttpStatus.OK, carts, "success"));
    }

    @PostMapping("/items")
    public ResponseEntity<ApiResponse> addToCart(
            @AuthenticationPrincipal User user,
            @Valid @RequestBody AddToCartRequest addToCartRequest
    ) {
        UUID productId = addToCartRequest.getProductId();
        Integer quantity = addToCartRequest.getQuantity();

        CartItemDto addedItem = cartService.addToCart(user.getId(), productId, quantity);
        String message = "Product %s added to cart".formatted(addedItem.getProductName());
        return ResponseEntity.ok(new ApiResponse(HttpStatus.OK, null, message));
    }

    @DeleteMapping("/items/{productId}")
    public ResponseEntity<ApiResponse> removeFromCart(
            @AuthenticationPrincipal User user,
            @PathVariable UUID productId
    ) {
        CartItemDto removedItem = cartService.removeFromCart(user.getId(), productId);
//        String message = "Product %s removed form cart".formatted(removedItem.getProductName());
        return ResponseEntity.noContent().build();
    }
}
