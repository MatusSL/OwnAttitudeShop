package com.ownattitude.shop.service.cart;

import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.CartItem;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.enums.CartStatus;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductSize;
import com.ownattitude.shop.enums.Role;
import com.ownattitude.shop.repository.CartItemRepository;
import com.ownattitude.shop.repository.CartRepository;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("e2e")
@SpringBootTest
@Transactional
public class CartServiceIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CartRepository cartRepository;

    @Autowired
    private CartItemRepository cartItemRepository;

    @Autowired
    private CartService cartService;

    @Autowired
    private EntityManager entityManager;

    @Test
    void deletesCartItemWhenRemovedFromCart() {
        User user = User.builder()
            .displayName("Cart Test User")
            .email(UUID.randomUUID() + "@example.com")
            .passwordHash("test-password")
            .role(Role.USER)
            .build();
        userRepository.saveAndFlush(user);

        Product product = Product.builder()
            .name("Integration Test Product")
            .price(new BigDecimal("25.00"))
            .size(ProductSize.MEDIUM)
            .weight(new BigDecimal("0.30"))
            .stock(10)
            .description("Product used by the cart integration test")
            .category(ProductCategory.TSHIRT)
            .build();
        productRepository.saveAndFlush(product);

        Cart cart = Cart.builder()
            .user(user)
            .build();

        CartItem item = CartItem.builder()
            .product(product)
            .quantity(2)
            .build();

        cart.addItem(item);
        cartRepository.saveAndFlush(cart);

        UUID itemId = item.getId();

        cart.removeItem(item);

        entityManager.flush();
        entityManager.clear();

        assertThat(cartItemRepository.findById(itemId)).isEmpty();
    }

    @Test
    void loadsCartItemsAndProductsWithEntityGraph() {
        User user = User.builder()
            .displayName("Entity Graph Test User")
            .email(UUID.randomUUID() + "@example.com")
            .passwordHash("test-password")
            .role(Role.USER)
            .build();
        userRepository.saveAndFlush(user);

        Product product = Product.builder()
            .name("Entity Graph Test Product")
            .price(new BigDecimal("30.00"))
            .size(ProductSize.LARGE)
            .weight(new BigDecimal("0.40"))
            .stock(8)
            .description("Product used to verify the cart entity graph")
            .category(ProductCategory.HOODIE)
            .build();
        productRepository.saveAndFlush(product);

        Cart cart = Cart.builder()
            .user(user)
            .build();

        CartItem item = CartItem.builder()
            .product(product)
            .quantity(2)
            .build();
        cart.addItem(item);
        cartRepository.saveAndFlush(cart);

        entityManager.clear();

        var loadedCarts = cartRepository.findAllByUserId(user.getId());

        // Detach everything so a lazy association cannot silently query again.
        entityManager.clear();

        assertThat(loadedCarts).hasSize(1);

        Cart loadedCart = loadedCarts.getFirst();
        assertThat(Hibernate.isInitialized(loadedCart.getItems())).isTrue();
        assertThat(loadedCart.getItems()).hasSize(1);

        CartItem loadedItem = loadedCart.getItems().getFirst();
        assertThat(Hibernate.isInitialized(loadedItem.getProduct())).isTrue();
        assertThat(loadedItem.getProduct().getId()).isEqualTo(product.getId());
        assertThat(loadedItem.getProduct().getName()).isEqualTo("Entity Graph Test Product");
    }

    @Test
    void addingItemToCartCreatesCart() {
        User user = User.builder()
            .displayName("TEST-Name")
            .passwordHash("TEST-Password")
            .email(UUID.randomUUID() + "@gmail.com")
            .role(Role.USER)
            .build();
        userRepository.saveAndFlush(user);

        Product product = Product.builder()
            .name("TEST-Product")
            .stock(5)
            .price(new BigDecimal("10.99"))
            .description("TEST-Product-Description")
            .category(ProductCategory.ACCESSORY)
            .size(ProductSize.MEDIUM)
            .weight(new BigDecimal("300"))
            .build();
        productRepository.saveAndFlush(product);

        UUID userId = user.getId();
        UUID productId = product.getId();

        cartService.addToCart(userId, productId, 2);
        entityManager.flush();

        entityManager.clear();

        Cart cart = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE)
                .orElseThrow();

        assertThat(cart.getId()).isNotNull();
        assertThat(cart.getUser().getId()).isEqualTo(userId);
        assertThat(cart.getItems().getFirst().getProduct().getId()).isEqualTo(productId);
        assertThat(cart.getItems().getFirst().getCart().getStatus()).isEqualTo(CartStatus.ACTIVE);

        CartItem item = cartItemRepository.findByCartIdAndProductId(cart.getId(), productId)
                .orElseThrow();

        assertThat(item.getId()).isNotNull();
        assertThat(item.getCart()).isSameAs(cart);
        assertThat(item.getProduct().getId()).isEqualTo(productId);
        assertThat(item.getQuantity()).isEqualTo(2);

        assertThat(cart.getItems()).extracting(CartItem::getId)
                .containsExactly(item.getId());
    }

    @Test
    void addingSameProductIncreasesQuantity() {
        User user = User.builder()
            .displayName("TEST-Name")
            .passwordHash("TEST-Password")
            .email(UUID.randomUUID() + "@gmail.com")
            .role(Role.USER)
            .build();
        userRepository.saveAndFlush(user);

        Product product = Product.builder()
            .name("TEST-Product")
            .stock(5)
            .price(new BigDecimal("10.99"))
            .description("TEST-Product-Description")
            .category(ProductCategory.ACCESSORY)
            .size(ProductSize.MEDIUM)
            .weight(new BigDecimal("300"))
            .build();
        productRepository.saveAndFlush(product);

        UUID userId = user.getId();
        UUID productId = product.getId();

        cartService.addToCart(userId, productId, 2);
        cartService.addToCart(userId, productId, 3);
        entityManager.flush();

        entityManager.clear();

        Cart cart = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE)
                .orElseThrow();

        assertThat(cart.getId()).isNotNull();
        assertThat(cart.getUser().getId()).isEqualTo(userId);
        assertThat(cart.getItems()).hasSize(1);

        CartItem item = cartItemRepository.findByCartIdAndProductId(cart.getId(), productId)
                .orElseThrow();

        assertThat(item.getProduct().getId()).isEqualTo(productId);
        assertThat(item.getQuantity()).isEqualTo(5);
    }
}
