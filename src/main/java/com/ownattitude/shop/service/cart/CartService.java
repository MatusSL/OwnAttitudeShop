package com.ownattitude.shop.service.cart;

import com.ownattitude.shop.dto.CartDto;
import com.ownattitude.shop.dto.CartItemDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.CartItem;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.enums.CartStatus;
import com.ownattitude.shop.exceptions.CartException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.repository.CartItemRepository;
import com.ownattitude.shop.repository.CartRepository;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CartService implements ICartService {
    private final CartRepository cartRepository;
    private final UserRepository userRepository;
    private final ProductRepository productRepository;
    private final CartItemRepository cartItemRepository;

    @Override
    @Transactional(readOnly = true)
    public List<CartDto> getAllByUserId(UUID userId) {
        return cartRepository.findAllByUserId(userId)
                .stream()
                .map(this::toCartDto)
                .toList();
    }

    private CartDto toCartDto(Cart cart) {
        CartDto dto = new CartDto();
        dto.setId(cart.getId());
        dto.setItems(
                cart.getItems()
                        .stream()
                        .map(this::toCartItemDto)
                        .toList()
        );
        dto.setStatus(cart.getStatus());
        return dto;
    }

    @Transactional
    protected Optional<Cart> findActiveCartForUpdate(UUID userId) {
        return cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE);
    }

    private Cart createCart(User user) {
        Cart cart = new Cart();
        cart.setUser(user);
        cartRepository.save(cart);
        return cart;
    }

    @Override
    @Transactional
    public CartItemDto addToCart(UUID userId, UUID productId, Integer quantity) throws CartException, ResourceNotFoundException {
        if (quantity <= 0) {
            throw new CartException(
                    "Cart quantity must be positive",
                    userId.toString(),
                    productId.toString()
            );
        }

        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found", "user", userId.toString()));

        Cart cart = findActiveCartForUpdate(userId).orElseGet(() -> createCart(user));

        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found", "product", productId.toString()));

        if (quantity > product.getStock()) {
            throw new CartException(
                    "Cannot buy more than stock",
                    userId.toString(),
                    productId.toString()
            );
        }

        Optional<CartItem> existingCartItem = cartItemRepository.findByCartIdAndProductId(cart.getId(), productId);

        if (existingCartItem.isPresent()) {
            CartItem presentCartItem = existingCartItem.get();
            Integer currentQuantity = presentCartItem.getQuantity();

            if (currentQuantity == null) {
                presentCartItem.setQuantity(quantity);
                return toCartItemDto(presentCartItem);
            }

            if (currentQuantity + quantity > product.getStock()) {
                throw new CartException(
                        "Cannot buy more than stock",
                        userId.toString(),
                        productId.toString()
                );
            }

            presentCartItem.setQuantity(presentCartItem.getQuantity() + quantity);
            return toCartItemDto(presentCartItem);
        }

        CartItem item = new CartItem();

        item.setProduct(product);
        item.setQuantity(quantity);

        cart.addItem(item);
        cartItemRepository.save(item);
        return toCartItemDto(item);
    }

    @Override
    @Transactional
    public CartItemDto removeFromCart(UUID userId, UUID productId) {
        Cart cart = findActiveCartForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart not found", "cart", userId.toString()));

        CartItem item = cartItemRepository.findByCartIdAndProductId(cart.getId(), productId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart item not found", "cartItem", productId.toString()));

        cart.removeItem(item);
        return toCartItemDto(item);
    }

    private CartItemDto toCartItemDto(CartItem item) {
        CartItemDto dto = new CartItemDto();
        Product product = item.getProduct();

        dto.setId(item.getId());
        dto.setPrice(product.getPrice());
        dto.setProductId(product.getId());
        dto.setQuantity(item.getQuantity());
        dto.setProductName(product.getName());
        return dto;
    }
}
