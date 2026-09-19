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
        User user = new User();
        user.setDisplayName("Cart Test User");
        user.setEmail(UUID.randomUUID() + "@example.com");
        user.setPasswordHash("test-password");
        user.setRole(Role.USER);
        userRepository.saveAndFlush(user);

        Product product = new Product();
        product.setName("Integration Test Product");
        product.setPrice(new BigDecimal("25.00"));
        product.setSize(ProductSize.MEDIUM);
        product.setWeight(new BigDecimal("0.30"));
        product.setStock(10);
        product.setDescription("Product used by the cart integration test");
        product.setCategory(ProductCategory.TSHIRT);
        productRepository.saveAndFlush(product);

        Cart cart = new Cart();
        cart.setUser(user);

        CartItem item = new CartItem();
        item.setProduct(product);
        item.setQuantity(2);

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
        User user = new User();
        user.setDisplayName("Entity Graph Test User");
        user.setEmail(UUID.randomUUID() + "@example.com");
        user.setPasswordHash("test-password");
        user.setRole(Role.USER);
        userRepository.saveAndFlush(user);

        Product product = new Product();
        product.setName("Entity Graph Test Product");
        product.setPrice(new BigDecimal("30.00"));
        product.setSize(ProductSize.LARGE);
        product.setWeight(new BigDecimal("0.40"));
        product.setStock(8);
        product.setDescription("Product used to verify the cart entity graph");
        product.setCategory(ProductCategory.HOODIE);
        productRepository.saveAndFlush(product);

        Cart cart = new Cart();
        cart.setUser(user);

        CartItem item = new CartItem();
        item.setProduct(product);
        item.setQuantity(2);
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
        User user = new User();
        user.setDisplayName("TEST-Name");
        user.setPasswordHash("TEST-Password");
        user.setEmail(UUID.randomUUID() + "@gmail.com");
        user.setRole(Role.USER);
        userRepository.saveAndFlush(user);

        Product product = new Product();
        product.setName("TEST-Product");
        product.setStock(5);
        product.setPrice(new BigDecimal("10.99"));
        product.setDescription("TEST-Product-Description");
        product.setCategory(ProductCategory.ACCESSORY);
        product.setSize(ProductSize.MEDIUM);
        product.setWeight(new BigDecimal("300"));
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
        User user = new User();
        user.setDisplayName("TEST-Name");
        user.setPasswordHash("TEST-Password");
        user.setEmail(UUID.randomUUID() + "@gmail.com");
        user.setRole(Role.USER);
        userRepository.saveAndFlush(user);

        Product product = new Product();
        product.setName("TEST-Product");
        product.setStock(5);
        product.setPrice(new BigDecimal("10.99"));
        product.setDescription("TEST-Product-Description");
        product.setCategory(ProductCategory.ACCESSORY);
        product.setSize(ProductSize.MEDIUM);
        product.setWeight(new BigDecimal("300"));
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
