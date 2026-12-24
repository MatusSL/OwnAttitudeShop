package com.ownattitude.shop.service.cart;

import com.ownattitude.shop.dto.CartDto;
import com.ownattitude.shop.dto.CartItemDto;
import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.CartItem;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.enums.CartStatus;
import com.ownattitude.shop.exceptions.CartException;
import com.ownattitude.shop.exceptions.CartUnavailableException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.repository.CartItemRepository;
import com.ownattitude.shop.repository.CartRepository;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CartService implements ICartService {
    private final CartRepository cartRepository;
    private final UserRepository userRepository;
    private final ProductRepository productRepository;
    private final CartItemRepository cartItemRepository;
    private final EntityManager entityManager;

    @Override
    @Transactional(readOnly = true)
    public List<CartDto> getAllCartsByUserId(UUID userId) {
        return cartRepository.findAllByUserId(userId)
            .stream()
            .map(this::toCartDto)
            .toList();
    }

    @Override
    public Cart getCartByUserIdAndStatus(UUID userId, CartStatus cartStatus) {
        return cartRepository.findByUserIdAndStatus(userId, cartStatus)
            .orElseThrow(() -> new ResourceNotFoundException("Active cart not found", "cart", userId.toString()));
    }

    private CartDto toCartDto(Cart cart) {
        return CartDto.builder()
            .id(cart.getId())
            .items(cart.getItems()
                .stream()
                .map(this::toCartItemDto)
                .toList()
            )
            .status(cart.getStatus())
            .build();
    }

    protected Optional<Cart> findActiveCartForUpdate(UUID userId) {
        return cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE);
    }

    private Optional<CartItem> getCartItemByCartAndProductId(Cart cart, UUID productId) {
        return cartItemRepository.findByCartIdAndProductId(cart.getId(), productId);
    }

    private Cart createCart(User user) {
        Cart cart = Cart.builder()
            .user(user)
            .build();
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
                productId.toString(),
                null, quantity, null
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
                productId.toString(),
                cart.getId(), quantity, product.getStock()
            );
        }

        Optional<CartItem> existingCartItem = getCartItemByCartAndProductId(cart, productId);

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
                    productId.toString(),
                    cart.getId(), currentQuantity + quantity, product.getStock()
                );
            }

            presentCartItem.setQuantity(presentCartItem.getQuantity() + quantity);
            return toCartItemDto(presentCartItem);
        }

        CartItem item = CartItem.builder()
            .product(product)
            .quantity(quantity)
            .build();

        cart.addItem(item);
        cartItemRepository.save(item);
        return toCartItemDto(item);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Cart freezeForCheckout(UUID cartId) throws ResourceNotFoundException, IllegalStateException {
        Cart cart = cartRepository.findByIdForUpdate(cartId)
            .orElseThrow(() -> new ResourceNotFoundException("Cart not found", "cart", cartId.toString()));

        if (!cart.getStatus().canTransitionTo(CartStatus.CHECKOUT_PENDING)) {
            throw new IllegalStateException("Cart is no longer available for checkout");
        }

        cart.setStatus(CartStatus.CHECKOUT_PENDING);
        return cart;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkoutCart(Cart cart) {
        if (cart == null) {
            return; // Historical orders have no original cart reference.
        }
        // Deliberately unguarded: payment is already captured, so a webhook must never be rejected here.
        cart.setStatus(CartStatus.CHECKED_OUT);
        cartRepository.save(cart);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreCart(Cart cart) {
        if (cart == null) {
            return;
        }
        
        entityManager.refresh(cart, LockModeType.PESSIMISTIC_WRITE);
        if (!cart.getStatus().canTransitionTo(CartStatus.ACTIVE)) {
            return;
        }

        UUID userId = cart.getUser().getId();
        userRepository.findByIdForUpdate(userId)
            .orElseThrow(() -> new ResourceNotFoundException("User not found", "user", userId.toString()));

        Optional<Cart> newCart = findActiveCartForUpdate(userId);
        if (newCart.isPresent() && !newCart.get().getItems().isEmpty()) {
            cart.setStatus(CartStatus.ABANDONED);
            log.info("Cancelled checkout cart abandoned, cartId={}", cart.getId());
            return;
        }

        if (newCart.isPresent()) {
            newCart.get().setStatus(CartStatus.ABANDONED);
            cartRepository.flush();
        }

        cart.setStatus(CartStatus.ACTIVE);
        log.info("Cancelled checkout cart restored, cartId={}", cart.getId());
    }

    @Override
    @Transactional
    public void removeFromCart(UUID userId, UUID productId) {
        Cart cart = findActiveCartForUpdate(userId)
            .orElseThrow(() -> new ResourceNotFoundException("Cart not found", "cart", userId.toString()));

        CartItem item = getCartItemByCartAndProductId(cart, productId)
            .orElseThrow(() -> new ResourceNotFoundException("Cart item not found", "cartItem", productId.toString()));

        cart.removeItem(item);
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
