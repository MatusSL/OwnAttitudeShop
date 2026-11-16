package com.ownattitude.shop.service.order;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.entity.*;
import com.ownattitude.shop.enums.OrderStatus;
import com.ownattitude.shop.repository.OrderRepository;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.product.ProductService;
import com.ownattitude.shop.service.stripeevent.StripeEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {
    @Mock
    private OrderRepository repository;
    @Mock
    private StripeEventService stripeEventService;
    @Mock
    private CartService cartService;
    @Mock
    private ProductService productService;

    private OrderService service;
    private final UUID userId = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private User user;

    @BeforeEach
    void setUp() {
        service = new OrderService(repository, cartService, productService, stripeEventService);
        user = User.builder().id(userId).displayName("Customer").build();
    }

    @Test
    void createsPendingOrderWithExactTotalAndIndependentSnapshots() {
        var cart = Cart.builder().user(user).build();
        var shirt = Product.builder().id(UUID.randomUUID()).name("Shirt").price(new BigDecimal("24.90")).build();
        var hoodie = Product.builder().id(UUID.randomUUID()).name("Hoodie").price(new BigDecimal("49.95")).build();
        cart.addItem(CartItem.builder().product(shirt).quantity(12).build());
        cart.addItem(CartItem.builder().product(hoodie).quantity(2).build());
        when(repository.findByUser_IdAndIdempotencyKey(userId, key)).thenReturn(Optional.empty());
        when(repository.save(any(Order.class))).thenAnswer(call -> call.getArgument(0));
        when(cartService.freezeForCheckout(cart.getId())).thenReturn(cart);

        Order saved = service.findOrCreateOrder(cart, key);

        assertThat(saved.getUser()).isSameAs(user);
        assertThat(saved.getIdempotencyKey()).isEqualTo(key);
        assertThat(saved.getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(saved.getCurrency()).isEqualTo("eur");
        assertThat(saved.getTotal()).isEqualByComparingTo("398.70");
        assertThat(saved.getPaymentSessionId()).isNull();
        assertThat(saved.getItems()).hasSize(2).allSatisfy(item -> assertThat(item.getOrder()).isSameAs(saved));
        assertThat(saved.getItems().getFirst().getProduct()).isSameAs(shirt);
        shirt.setName("Renamed");
        shirt.setPrice(new BigDecimal("99.99"));
        cart.getItems().getFirst().setQuantity(1);
        assertThat(saved.getItems().getFirst().getProductName()).isEqualTo("Shirt");
        assertThat(saved.getItems().getFirst().getUnitPrice()).isEqualByComparingTo("24.90");
        assertThat(saved.getItems().getFirst().getQuantity()).isEqualTo(12);
        assertThat(saved.getTotal()).isEqualByComparingTo("398.70");
    }

    @Test
    void reusesExistingOrderWithoutRebuildingFromChangedCart() {
        var cart = Cart.builder().user(user).build();
        Order existing = order(UUID.randomUUID());
        when(repository.findByUser_IdAndIdempotencyKey(userId, key)).thenReturn(Optional.of(existing));
        assertThat(service.findOrCreateOrder(cart, key)).isSameAs(existing);
        verify(repository, never()).save(any());
    }

    @Test
    void lookupUsesUserThenKey() {
        when(repository.findByUser_IdAndIdempotencyKey(userId, key)).thenReturn(Optional.empty());
        assertThat(service.findByUserIdAndIdempotencyKey(userId, key)).isEmpty();
        verify(repository).findByUser_IdAndIdempotencyKey(userId, key);
    }

    @Test
    void attachesSessionToExistingOrder() {
        Order existing = order(UUID.randomUUID());
        when(repository.findByIdForUpdate(existing.getId())).thenReturn(Optional.of(existing));
        service.attachPaymentSessionId(existing.getId(), "cs_test_123");
        assertThat(existing.getPaymentSessionId()).isEqualTo("cs_test_123");
        verify(repository).save(existing);
    }

    @Test
    void attachingSessionMustNotResetAnAlreadyPaidOrder() {
        Order existing = order(UUID.randomUUID());
        existing.setStatus(OrderStatus.PAID);
        when(repository.findByIdForUpdate(existing.getId())).thenReturn(Optional.of(existing));

        service.attachPaymentSessionId(existing.getId(), "cs_test_123");

        assertThat(existing.getPaymentSessionId()).isEqualTo("cs_test_123");
        assertThat(existing.getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void userPagePreservesIdOrderingAndMetadataDespiteUnorderedFetch() {
        Order first = order(UUID.randomUUID());
        Order second = order(UUID.randomUUID());
        var pageable = PageRequest.of(1, 2);
        when(repository.findOrderIdsByUserIdAndStatus(userId, OrderStatus.PAID, pageable))
            .thenReturn(new PageImpl<>(List.of(first.getId(), second.getId()), pageable, 9));
        when(repository.findAllByIdIn(List.of(first.getId(), second.getId()))).thenReturn(List.of(second, first));

        var page = service.getAllOrdersByUserId(userId, pageable);

        assertThat(page.getContent()).extracting(OrderDto::getId).containsExactly(first.getId(), second.getId());
        assertThat(page.getPage()).isEqualTo(1);
        assertThat(page.getSize()).isEqualTo(2);
        assertThat(page.getTotalElements()).isEqualTo(9);
        assertThat(page.getTotalPages()).isEqualTo(5);
    }

    @Test
    void adminPagePreservesOrderAndIncludesAllStatuses() {
        Order pending = order(UUID.randomUUID());
        Order paid = order(UUID.randomUUID());
        paid.setStatus(OrderStatus.PAID);
        var pageable = PageRequest.of(0, 2);
        when(repository.findAllOrderIds(pageable))
            .thenReturn(new PageImpl<>(List.of(pending.getId(), paid.getId()), pageable, 5));
        when(repository.findAllByIdIn(List.of(pending.getId(), paid.getId()))).thenReturn(List.of(paid, pending));
        var page = service.getAllOrders(pageable);
        assertThat(page.getContent()).extracting(OrderDto::getStatus)
            .containsExactly(OrderStatus.PENDING_PAYMENT, OrderStatus.PAID);
        assertThat(page.getTotalElements()).isEqualTo(5);
        verify(repository, never()).findOrderIdsByUserIdAndStatus(any(), any(), any());
    }

    @Test
    void userPageBeyondEndKeepsNonzeroTotalAndSkipsEntityFetch() {
        var pageable = PageRequest.of(5, 20);
        when(repository.findOrderIdsByUserIdAndStatus(userId, OrderStatus.PAID, pageable))
            .thenReturn(new PageImpl<>(List.of(), pageable, 53));
        var page = service.getAllOrdersByUserId(userId, pageable);
        assertThat(page.getContent()).isEmpty();
        assertThat(page.getPage()).isEqualTo(5);
        assertThat(page.getTotalElements()).isEqualTo(53);
        assertThat(page.getTotalPages()).isEqualTo(3);
        verify(repository, never()).findAllByIdIn(any());
    }

    @Test
    void emptyAdminPageSkipsEntityFetch() {
        var pageable = PageRequest.of(0, 20);
        when(repository.findAllOrderIds(pageable)).thenReturn(new PageImpl<>(List.of(), pageable, 0));
        var page = service.getAllOrders(pageable);
        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isZero();
        verify(repository, never()).findAllByIdIn(any());
    }

    @Test
    void dtoContainsSnapshotValuesRatherThanCurrentProductValues() {
        Order saved = order(UUID.randomUUID());
        saved.setBuyerName("Original Buyer");
        Product product = Product.builder().id(UUID.randomUUID()).name("Current name").price(new BigDecimal("99.00")).build();
        UUID itemId = UUID.randomUUID();
        saved.addItem(OrderItem.builder().id(itemId).product(product).productName("Purchased name")
            .unitPrice(new BigDecimal("10.00")).quantity(2).build());
        var pageable = PageRequest.of(0, 20);
        when(repository.findOrderIdsByUserIdAndStatus(userId, OrderStatus.PAID, pageable))
            .thenReturn(new PageImpl<>(List.of(saved.getId()), pageable, 1));
        when(repository.findAllByIdIn(List.of(saved.getId()))).thenReturn(List.of(saved));
        var dto = service.getAllOrdersByUserId(userId, pageable).getContent().getFirst();
        assertThat(dto.getUserDisplayName()).isEqualTo("Original Buyer");
        assertThat(dto.getItems().getFirst().getId()).isEqualTo(itemId);
        assertThat(dto.getItems().getFirst().getProductId()).isEqualTo(product.getId());
        assertThat(dto.getItems().getFirst().getProductName()).isEqualTo("Purchased name");
        assertThat(dto.getItems().getFirst().getUnitPrice()).isEqualByComparingTo("10.00");
        assertThat(dto.getItems().getFirst().getQuantity()).isEqualTo(2);
    }

    private Order order(UUID id) {
        return Order.builder().id(id).user(user).idempotencyKey(key)
            .currency("eur").total(new BigDecimal("20.00")).build();
    }
}
