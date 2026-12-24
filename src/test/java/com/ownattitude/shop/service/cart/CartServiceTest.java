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
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class CartServiceTest {

    @Mock
    CartRepository cartRepository;

    @Mock
    UserRepository userRepository;

    @Mock
    ProductRepository productRepository;

    @Mock
    CartItemRepository cartItemRepository;

    @Mock
    EntityManager entityManager;

    private CartService cartService;

    @BeforeEach
    void setUp() {
        cartService = new CartService(
            cartRepository,
            userRepository,
            productRepository,
            cartItemRepository,
            entityManager
        );
    }

    @Test
    void rejectsNegativeQuantity() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        Integer quantity = -1;

        assertThatThrownBy(() ->
            cartService.addToCart(userId, productId, quantity)
        )
            .isInstanceOf(CartException.class)
            .hasMessage("Cart quantity must be positive");

        verifyNoInteractions(
            cartRepository,
            userRepository,
            productRepository,
            cartItemRepository
        );
    }

    @Test
    void rejectZeroQuantity() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        Integer quantity = 0;

        assertThatThrownBy(() ->
            cartService.addToCart(userId, productId, quantity)
        )
            .isInstanceOf(CartException.class)
            .hasMessage("Cart quantity must be positive");

        verifyNoInteractions(
            cartRepository,
            userRepository,
            productRepository,
            cartItemRepository
        );
    }

    @Test
    void throwsWhenProductNotFound() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();

        User user = User.builder()
            .id(userId)
            .build();

        Cart cart = Cart.builder()
            .id(cartId)
            .user(user)
            .build();

        when(userRepository.findByIdForUpdate(userId))
            .thenReturn(Optional.of(user));

        when(cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE))
            .thenReturn(Optional.of(cart));

        when(productRepository.findById(productId))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
            cartService.addToCart(userId, productId, 10)
        )
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessage("Product not found");

        verify(userRepository).findByIdForUpdate(userId);
        verify(cartRepository).findByUserIdForUpdate(userId, CartStatus.ACTIVE);
        verify(productRepository).findById(productId);

        verifyNoInteractions(cartItemRepository);
    }

    @Test
    void addsProductToExistingCart() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();

        User user = User.builder()
            .id(userId)
            .build();

        Cart cart = Cart.builder()
            .id(cartId)
            .user(user)
            .build();

        Product product = Product.builder()
            .id(productId)
            .stock(10)
            .name("TEST-Product")
            .price(new BigDecimal("19.90"))
            .build();

        when(userRepository.findByIdForUpdate(userId))
            .thenReturn(Optional.of(user));

        when(cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE))
            .thenReturn(Optional.of(cart));

        when(productRepository.findById(productId))
            .thenReturn(Optional.of(product));

        when(cartItemRepository.findByCartIdAndProductId(cartId, productId))
            .thenReturn(Optional.empty());

        CartItemDto result = cartService.addToCart(userId, productId, 5);
        assertThat(cart.getItems()).hasSize(1);

        CartItem addedItem = cart.getItems().getFirst();
        assertThat(addedItem.getProduct()).isSameAs(product);
        assertThat(addedItem.getCart()).isSameAs(cart);
        assertThat(addedItem.getQuantity()).isEqualTo(5);

        assertThat(result.getProductId()).isEqualTo(productId);
        assertThat(result.getProductName()).isEqualTo("TEST-Product");
        assertThat(result.getPrice()).isEqualByComparingTo("19.90");

        verify(cartItemRepository).save(addedItem);
        verify(cartRepository, never()).save(any(Cart.class));
    }

    @Test
    void createsCartIfNotPresent() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID generatedCartId = UUID.randomUUID();

        User user = User.builder()
            .id(userId)
            .build();

        Product product = Product.builder()
            .id(productId)
            .name("TEST-Product")
            .price(new BigDecimal("20.00"))
            .stock(20)
            .build();

        when(userRepository.findByIdForUpdate(userId))
            .thenReturn(Optional.of(user));

        when(cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE))
            .thenReturn(Optional.empty());

        when(cartRepository.save(any(Cart.class)))
            .thenAnswer(invocation -> {
                Cart savedCart = invocation.getArgument(0);
                savedCart.setId(generatedCartId);
                return savedCart;
            });

        when(productRepository.findById(productId))
            .thenReturn(Optional.of(product));

        when(cartItemRepository.findByCartIdAndProductId(
            generatedCartId,
            productId
        )).thenReturn(Optional.empty());

        CartItemDto result = cartService.addToCart(userId, productId, 3);

        ArgumentCaptor<Cart> cartCaptor = ArgumentCaptor.forClass(Cart.class);
        verify(cartRepository).save(cartCaptor.capture());

        Cart createdCart = cartCaptor.getValue();

        assertThat(createdCart.getId()).isEqualTo(generatedCartId);
        assertThat(createdCart.getUser()).isSameAs(user);
        assertThat(createdCart.getStatus()).isEqualTo(CartStatus.ACTIVE);
        assertThat(createdCart.getItems()).hasSize(1);

        CartItem addedItem = createdCart.getItems().getFirst();

        assertThat(addedItem.getCart()).isSameAs(createdCart);
        assertThat(addedItem.getProduct()).isSameAs(product);
        assertThat(addedItem.getQuantity()).isEqualTo(3);

        assertThat(result.getProductId()).isEqualTo(productId);
        assertThat(result.getQuantity()).isEqualTo(3);

        verify(cartItemRepository).save(addedItem);
    }

    @Test
    void increasesQuantityIfProductIsAlreadyInCart() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID cartItemId = UUID.randomUUID();

        User user = User.builder()
            .id(userId)
            .build();

        Product product = Product.builder()
            .id(productId)
            .name("TEST-PRODUCT")
            .price(new BigDecimal("10.00"))
            .stock(10)
            .build();

        Cart cart = Cart.builder()
            .id(cartId)
            .user(user)
            .build();

        CartItem cartItem = CartItem.builder()
            .id(cartItemId)
            .product(product)
            .quantity(5)
            .build();

        cart.addItem(cartItem);

        when(userRepository.findByIdForUpdate(userId))
            .thenReturn(Optional.of(user));

        when(cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE))
            .thenReturn(Optional.of(cart));

        when(productRepository.findById(productId))
            .thenReturn(Optional.of(product));

        when(cartItemRepository.findByCartIdAndProductId(
            cartId,
            productId
        )).thenReturn(Optional.of(cartItem));


        CartItemDto result = cartService.addToCart(userId, productId, 3);

        assertThat(cart.getItems()).hasSize(1);
        assertThat(cartItem.getQuantity()).isEqualTo(8);

        assertThat(result.getId()).isEqualTo(cartItemId);
        assertThat(result.getProductId()).isEqualTo(productId);
        assertThat(result.getQuantity()).isEqualTo(8);
        assertThat(result.getProductName()).isEqualTo("TEST-PRODUCT");

        verify(cartItemRepository, never()).save(any(CartItem.class));
    }

    @Test
    void rejectsQuantityIncreaseWhenTotalExceedsStock() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID cartItemId = UUID.randomUUID();

        User user = User.builder()
            .id(userId)
            .build();

        Product product = Product.builder()
            .id(productId)
            .name("TEST-PRODUCT")
            .price(new BigDecimal("10.00"))
            .stock(10)
            .build();

        Cart cart = Cart.builder()
            .id(cartId)
            .user(user)
            .build();

        CartItem cartItem = CartItem.builder()
            .id(cartItemId)
            .product(product)
            .quantity(5)
            .build();

        cart.addItem(cartItem);

        when(userRepository.findByIdForUpdate(userId))
            .thenReturn(Optional.of(user));

        when(cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE))
            .thenReturn(Optional.of(cart));

        when(productRepository.findById(productId))
            .thenReturn(Optional.of(product));

        when(cartItemRepository.findByCartIdAndProductId(
            cartId,
            productId
        )).thenReturn(Optional.of(cartItem));


        assertThatThrownBy(() ->
            cartService.addToCart(userId, productId, 6)
        )
            .isInstanceOfSatisfying(CartException.class, exception -> {
                assertThat(exception).hasMessage("Cannot buy more than stock");
                assertThat(exception.getCartId()).isEqualTo(cartId);
                assertThat(exception.getRequestedQuantity()).isEqualTo(11);
                assertThat(exception.getAvailableStock()).isEqualTo(10);
            });

        assertThat(cart.getItems()).hasSize(1);
        assertThat(cart.getItems().getFirst().getQuantity()).isEqualTo(5);

        verify(cartItemRepository, never()).save(any(CartItem.class));
        verify(cartRepository, never()).save(any(Cart.class));
    }

    @Test
    void removesExistingProductFromCart() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID cartItemId = UUID.randomUUID();

        User user = User.builder()
            .id(userId)
            .build();

        Cart cart = Cart.builder()
            .id(cartId)
            .user(user)
            .build();

        Product product = Product.builder()
            .id(productId)
            .name("TEST-Product")
            .stock(10)
            .price(new BigDecimal("15.99"))
            .build();


        CartItem cartItem = CartItem.builder()
            .id(cartItemId)
            .quantity(5)
            .product(product)
            .build();

        cart.addItem(cartItem);

        when(cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE))
            .thenReturn(Optional.of(cart));

        when(cartItemRepository.findByCartIdAndProductId(cartId, productId))
            .thenReturn(Optional.of(cartItem));

        cartService.removeFromCart(userId, productId);

        assertThat(cart.getItems()).isEmpty();

        verify(cartRepository).findByUserIdForUpdate(userId, CartStatus.ACTIVE);
        verify(cartItemRepository).findByCartIdAndProductId(cartId, productId);
    }

    @Test
    void throwsWhenRemovingFromMissingCart() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        when(cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
            cartService.removeFromCart(userId, productId)
        )
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessage("Cart not found");

        verify(cartRepository).findByUserIdForUpdate(userId, CartStatus.ACTIVE);
        verifyNoInteractions(cartItemRepository);

        verifyNoInteractions(userRepository, productRepository);
    }

    @Test
    void throwsWhenRemovingProductNotInCart() {
        UUID userId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        Cart cart = Cart.builder()
            .id(cartId)
            .build();

        when(cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE)).thenReturn(Optional.of(cart));

        when(cartItemRepository.findByCartIdAndProductId(cartId, productId)).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
            cartService.removeFromCart(userId, productId)
        )
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessage("Cart item not found");

        assertThat(cart.getItems()).isEmpty();
        assertThat(cart.getId()).isEqualTo(cartId);

        verify(cartRepository).findByUserIdForUpdate(userId, CartStatus.ACTIVE);
        verify(cartItemRepository).findByCartIdAndProductId(cartId, productId);

        verifyNoInteractions(userRepository, productRepository);
    }

    @Test
    void mapsUserCartsToDtos() {
        UUID userId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID cartItemId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        Product product = Product.builder()
            .id(productId)
            .name("DTO Test Hoodie")
            .price(new BigDecimal("49.90"))
            .stock(12)
            .build();

        CartItem cartItem = CartItem.builder()
            .id(cartItemId)
            .product(product)
            .quantity(2)
            .build();

        Cart cart = Cart.builder()
            .id(cartId)
            .status(CartStatus.CHECKED_OUT)
            .build();
        cart.addItem(cartItem);

        when(cartRepository.findAllByUserId(userId))
            .thenReturn(List.of(cart));

        List<CartDto> result = cartService.getAllCartsByUserId(userId);

        assertThat(result).hasSize(1);

        CartDto cartDto = result.getFirst();

        assertThat(cartDto.getId()).isEqualTo(cartId);
        assertThat(cartDto.getStatus()).isEqualTo(CartStatus.CHECKED_OUT);
        assertThat(cartDto.getItems()).hasSize(1);

        CartItemDto itemDto = cartDto.getItems().getFirst();

        assertThat(itemDto.getId()).isEqualTo(cartItemId);
        assertThat(itemDto.getProductId()).isEqualTo(productId);
        assertThat(itemDto.getProductName()).isEqualTo("DTO Test Hoodie");
        assertThat(itemDto.getPrice()).isEqualByComparingTo("49.90");
        assertThat(itemDto.getQuantity()).isEqualTo(2);

        verify(cartRepository).findAllByUserId(userId);
        verifyNoInteractions(
            userRepository,
            productRepository,
            cartItemRepository
        );
    }

    @Test
    void returnsEmptyListWhenUserHasNoCarts() {
        UUID userId = UUID.randomUUID();

        when(cartRepository.findAllByUserId(userId))
            .thenReturn(List.of());

        List<CartDto> result = cartService.getAllCartsByUserId(userId);

        assertThat(result).isNotNull();
        assertThat(result).isEmpty();

        verify(cartRepository).findAllByUserId(userId);

        verifyNoInteractions(
            userRepository,
            productRepository,
            cartItemRepository
        );
    }

    @Test
    void throwsWhenAddingToCartForMissingUser() {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        Integer quantity = 1;

        when(userRepository.findByIdForUpdate(userId))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
            cartService.addToCart(userId, productId, quantity)
        )
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessage("User not found");

        verify(userRepository).findByIdForUpdate(userId);

        verifyNoInteractions(
            productRepository,
            cartRepository,
            cartItemRepository
        );
    }

    @Test
    void rejectsQuantityGreaterThanStock() {
        UUID userId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        User user = User.builder()
            .id(userId)
            .build();

        Cart cart = Cart.builder()
            .id(cartId)
            .user(user)
            .build();

        Product product = Product.builder()
            .id(productId)
            .stock(1)
            .build();

        when(userRepository.findByIdForUpdate(userId))
            .thenReturn(Optional.of(user));

        when(cartRepository.findByUserIdForUpdate(userId, CartStatus.ACTIVE))
            .thenReturn(Optional.of(cart));

        when(productRepository.findById(productId))
            .thenReturn(Optional.of(product));

        assertThatThrownBy(() ->
            cartService.addToCart(userId, productId, 2)
        )
            .isInstanceOf(CartException.class)
            .hasMessage("Cannot buy more than stock");

        verify(userRepository).findByIdForUpdate(userId);
        verify(cartRepository).findByUserIdForUpdate(userId, CartStatus.ACTIVE);
        verify(productRepository).findById(productId);


        verifyNoInteractions(cartItemRepository);
    }

}
