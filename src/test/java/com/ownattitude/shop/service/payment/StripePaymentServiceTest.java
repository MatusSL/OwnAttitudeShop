package com.ownattitude.shop.service.payment;

import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.CartItem;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.enums.CartStatus;
import com.ownattitude.shop.exceptions.CartException;
import com.ownattitude.shop.repository.CartRepository;
import com.stripe.StripeClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StripePaymentServiceTest {
    @Mock
    private CartRepository cartRepository;
    @Mock
    private StripeClient stripeClient;
    private StripePaymentService service;

    private final UUID userId = UUID.randomUUID();
    private final UUID idempotencyKey = UUID.randomUUID();

    private Cart cart;

    @BeforeEach
    void setUp() {
        service = new StripePaymentService(stripeClient, cartRepository);
        cart = Cart.builder()
            .id(UUID.randomUUID())
            .build();
        when(cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE)).thenReturn(Optional.of(cart));
    }

    private Product addItem(String price, int quantity, int stock) {
        Product product = Product.builder()
            .id(UUID.randomUUID())
            .price(new BigDecimal(price))
            .stock(stock)
            .build();
        CartItem item = CartItem.builder()
            .product(product)
            .quantity(quantity)
            .build();
        cart.addItem(item);
        return product;
    }

    @Test
    void rejectsEmptyCartWithUserContext() {
        assertThatThrownBy(() -> service.startCheckout(userId, idempotencyKey))
            .isInstanceOfSatisfying(CartException.class, ex -> {
                assertThat(ex.getMessage()).isEqualTo("Cart is empty");
                assertThat(ex.getUserId()).isEqualTo(userId.toString());
                assertThat(ex.getProductId()).isNull();
            });
        verifyNoInteractions(stripeClient);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsInvalidQuantitiesBeforeCalculatingPrice(int quantity) {
        Product product = addItem("0.00", quantity, 5);
        assertThatThrownBy(() -> service.startCheckout(userId, idempotencyKey))
            .isInstanceOfSatisfying(CartException.class, ex -> {
                assertThat(ex.getMessage()).isEqualTo("Cart item quantity must be greater than zero");
                assertThat(ex.getUserId()).isEqualTo(userId.toString());
                assertThat(ex.getProductId()).isEqualTo(product.getId().toString());
            });
        verifyNoInteractions(stripeClient);
    }

    @Test
    void rejectsInsufficientStockWithProductContext() {
        Product product = addItem("20.25", 2, 1);
        assertThatThrownBy(() -> service.startCheckout(userId, idempotencyKey))
            .isInstanceOfSatisfying(CartException.class, ex -> {
                assertThat(ex.getMessage()).isEqualTo("Requested quantity exceeds available stock");
                assertThat(ex.getProductId()).isEqualTo(product.getId().toString());
            });
        verifyNoInteractions(stripeClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-1.00"})
    void rejectsNonPositiveProductPriceEvenWhenOtherItemsArePaid(String price) {
        addItem("20.25", 2, 5);
        Product invalidProduct = addItem(price, 1, 5);
        assertThatThrownBy(() -> service.startCheckout(userId, idempotencyKey))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Product price must be greater than zero")
            .hasMessageContaining(invalidProduct.getId().toString());
        verifyNoInteractions(stripeClient);
    }
}
