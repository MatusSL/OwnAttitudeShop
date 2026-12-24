package com.ownattitude.shop.service.payment;

import com.ownattitude.shop.entity.*;
import com.ownattitude.shop.enums.CartStatus;
import com.ownattitude.shop.enums.CheckoutStage;
import com.ownattitude.shop.exceptions.CartException;
import com.ownattitude.shop.exceptions.CartUnavailableException;
import com.ownattitude.shop.exceptions.CheckoutException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.exceptions.StockUnavailableException;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.order.OrderService;
import com.stripe.StripeClient;
import com.stripe.exception.ApiException;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripePaymentServiceTest {
    @Mock(answer = org.mockito.Answers.RETURNS_DEEP_STUBS)
    private StripeClient stripeClient;
    @Mock
    private CartService cartService;
    @Mock
    private OrderService orderService;
    private StripePaymentService service;
    private final UUID userId = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private Cart cart;
    private Order order;

    @BeforeEach
    void setUp() {
        service = new StripePaymentService(stripeClient, cartService, orderService);
        ReflectionTestUtils.setField(service, "successUrl", "https://shop.example/checkout/success");
        ReflectionTestUtils.setField(service, "cancelUrl", "https://shop.example/checkout/cancel");
        cart = Cart.builder().id(UUID.randomUUID()).user(User.builder().id(userId).build()).build();
        order = Order.builder().id(UUID.randomUUID()).user(cart.getUser()).idempotencyKey(key)
            .currency("eur").total(new BigDecimal("49.80")).build();
        order.addItem(snapshot(new UUID(0, 1), "Saved shirt", "24.90", 2));
    }

    @Test
    void createsCheckoutFromSavedOrderAndAttachesSession() throws Exception {
        newCart();
        addCartItem("24.90", 2, 2);
        when(orderService.findOrCreateOrder(cart, key)).thenReturn(order);
        success();

        assertThat(service.startCheckout(userId, key)).isEqualTo("https://checkout.stripe.test/session");
        var params = params();
        assertThat(params.getClientReferenceId()).isEqualTo(order.getId().toString());
        assertThat(params.getMode()).isEqualTo(SessionCreateParams.Mode.PAYMENT);
        assertThat(params.getSuccessUrl()).isEqualTo("https://shop.example/checkout/success");
        assertThat(params.getCancelUrl()).isEqualTo("https://shop.example/checkout/cancel");
        assertThat(params.getLineItems()).hasSize(1);
        assertThat(params.getShippingAddressCollection().getAllowedCountries())
            .containsExactly(SessionCreateParams.ShippingAddressCollection.AllowedCountry.SK);
        assertThat(params.getPhoneNumberCollection().getEnabled()).isTrue();
        assertThat(params.getLineItems().getFirst().getQuantity()).isEqualTo(2);
        assertThat(params.getLineItems().getFirst().getPriceData().getUnitAmount()).isEqualTo(2490);
        verify(orderService).attachPaymentSessionId(order.getId(), "cs_test_saved");
    }

    @Test
    void existingOrderDoesNotReadOrValidateCurrentCart() throws Exception {
        existingOrder();
        success();
        service.startCheckout(userId, key);
        verifyNoInteractions(cartService);
        verify(orderService, never()).findOrCreateOrder(any(), any());
    }

    @Test
    void attachedSessionIsRetrievedRatherThanCreatedAgain() throws Exception {
        order.setPaymentSessionId("cs_existing");
        Session session = new Session();
        session.setId("cs_existing");
        session.setStatus("open");
        session.setUrl("https://checkout.stripe.test/existing");
        when(stripeClient.v1().checkout().sessions().retrieve("cs_existing")).thenReturn(session);
        assertThat(service.ensureCheckoutSession(order)).isSameAs(session);
        verify(stripeClient.v1().checkout().sessions(), never()).create(any(SessionCreateParams.class), any(RequestOptions.class));
    }

    @Test
    void oldUnattachedOrderCannotCreateAnotherSessionAfterStripeKeyRetention() {
        order.setCreatedAt(java.time.Instant.now().minus(java.time.Duration.ofHours(25)));
        assertThatThrownBy(() -> service.ensureCheckoutSession(order))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verifyNoInteractions(stripeClient, orderService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "complete"})
    void closedSessionCannotBeReplacedByAnotherPayableSession(String status) throws Exception {
        order.setPaymentSessionId("cs_existing");
        Session session = new Session();
        session.setStatus(status);
        when(stripeClient.v1().checkout().sessions().retrieve("cs_existing")).thenReturn(session);
        assertThatThrownBy(() -> service.ensureCheckoutSession(order))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verify(orderService, never()).restoreStock(any());
        verify(orderService, never()).attachPaymentSessionId(any(), any());
    }

    @Test
    void usesSnapshotsEvenAfterLiveProductChanges() throws Exception {
        var item = order.getItems().getFirst();
        item.setProduct(Product.builder().name("New product name").price(new BigDecimal("99.99")).stock(0).build());
        order.setCurrency("usd");
        existingOrder();
        success();
        service.startCheckout(userId, key);
        var price = params().getLineItems().getFirst().getPriceData();
        assertThat(price.getProductData().getName()).isEqualTo("Saved shirt");
        assertThat(price.getUnitAmount()).isEqualTo(2490);
        assertThat(price.getCurrency()).isEqualTo("usd");
    }

    @Test
    void retriesKeepSameKeyAndLineItemOrderRegardlessOfCollectionOrder() throws Exception {
        order.addItem(snapshot(new UUID(0, 2), "Saved hoodie", "49.95", 1));
        existingOrder();
        success();
        service.startCheckout(userId, key);
        Collections.reverse(order.getItems());
        service.startCheckout(userId, key);
        var params = ArgumentCaptor.forClass(SessionCreateParams.class);
        var options = ArgumentCaptor.forClass(RequestOptions.class);
        verify(stripeClient.v1().checkout().sessions(), times(2)).create(params.capture(), options.capture());
        assertThat(params.getAllValues().get(0).toMap()).isEqualTo(params.getAllValues().get(1).toMap());
        assertThat(options.getAllValues()).extracting(RequestOptions::getIdempotencyKey)
            .allSatisfy(value -> assertThat(value).contains(order.getId().toString()).doesNotContain(key.toString()));
        assertThat(options.getAllValues().get(0).getIdempotencyKey())
            .isEqualTo(options.getAllValues().get(1).getIdempotencyKey());
        assertThat(params.getAllValues().getFirst().getLineItems())
            .extracting(item -> item.getPriceData().getProductData().getName())
            .containsExactly("Saved shirt", "Saved hoodie");
    }

    @Test
    void sameClientKeyForDifferentUsersProducesDifferentStripeKeys() throws Exception {
        UUID otherUser = UUID.randomUUID();
        Order otherOrder = Order.builder().id(UUID.randomUUID()).currency("eur").build();
        otherOrder.addItem(snapshot(new UUID(0, 1), "Other shirt", "10.00", 1));
        existingOrder();
        when(orderService.findByUserIdAndIdempotencyKey(otherUser, key)).thenReturn(Optional.of(otherOrder));
        success();
        service.startCheckout(userId, key);
        service.startCheckout(otherUser, key);
        var options = ArgumentCaptor.forClass(RequestOptions.class);
        verify(stripeClient.v1().checkout().sessions(), times(2)).create(any(SessionCreateParams.class), options.capture());
        assertThat(options.getAllValues()).extracting(RequestOptions::getIdempotencyKey).doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @CsvSource({"0.01,1", "24.90,2490", "12.34,1234", "9999999999.99,999999999999"})
    void convertsEuroSnapshotsToExactMinorUnits(String price, long cents) throws Exception {
        order.getItems().getFirst().setUnitPrice(new BigDecimal(price));
        existingOrder();
        success();
        service.startCheckout(userId, key);
        assertThat(params().getLineItems().getFirst().getPriceData().getUnitAmount()).isEqualTo(cents);
    }

    @Test
    void rejectsEmptyCartBeforeCreatingOrderOrCallingStripe() {
        newCart();
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CartException.class, ex -> {
                assertThat(ex.getUserId()).isEqualTo(userId.toString());
                assertThat(ex.getProductId()).isNull();
            });
        verify(orderService, never()).findOrCreateOrder(any(), any());
        verifyNoInteractions(stripeClient);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void rejectsNonPositiveQuantity(int quantity) {
        newCart();
        Product product = addCartItem("24.90", quantity, 5);
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CartException.class, ex -> {
                assertThat(ex.getMessage()).contains("quantity");
                assertThat(ex.getUserId()).isEqualTo(userId.toString());
                assertThat(ex.getProductId()).isEqualTo(product.getId().toString());
            });
        verifyNoInteractions(stripeClient);
        verify(orderService, never()).findOrCreateOrder(any(), any());
    }

    @Test
    void rejectsQuantityAboveStock() {
        newCart();
        Product product = addCartItem("24.90", 3, 2);
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CartException.class, ex ->
                assertThat(ex.getProductId()).isEqualTo(product.getId().toString()));
        verifyNoInteractions(stripeClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-0.01", "-100.00"})
    void rejectsInvalidPriceEvenWhenOtherItemsArePositive(String price) {
        newCart();
        addCartItem("24.90", 1, 5);
        Product product = addCartItem(price, 1, 5);
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CartException.class, ex ->
                assertThat(ex.getProductId()).isEqualTo(product.getId().toString()));
        verifyNoInteractions(stripeClient);
    }

    @Test
    void missingCartPreservesCauseAndStage() {
        when(orderService.findByUserIdAndIdempotencyKey(userId, key)).thenReturn(Optional.empty());
        var failure = new ResourceNotFoundException("No active cart", "cart", userId.toString());
        when(cartService.getCartByUserIdAndStatus(userId, CartStatus.ACTIVE)).thenThrow(failure);
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CheckoutException.class, exception -> {
                assertThat(exception.getCause()).isSameAs(failure);
                assertThat(exception.getStage()).isEqualTo(CheckoutStage.ORDER_CREATION);
                assertThat(exception.getOrderId()).isNull();
            });
        verifyNoInteractions(stripeClient);
    }

    @Test
    void concurrentInsertConflictReloadsWinnerAndUsesItsSnapshots() throws Exception {
        validNewCart();
        when(orderService.findByUserIdAndIdempotencyKey(userId, key))
            .thenReturn(Optional.empty(), Optional.of(order));
        when(orderService.findOrCreateOrder(cart, key))
            .thenThrow(conflict("uk_orders_user_id_idempotency_key"));
        success();
        service.startCheckout(userId, key);
        verify(orderService, times(2)).findByUserIdAndIdempotencyKey(userId, key);
        assertThat(params().getClientReferenceId()).isEqualTo(order.getId().toString());
        assertThat(params().getLineItems().getFirst().getPriceData().getProductData().getName()).isEqualTo("Saved shirt");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"orders_total_check", "orders_user_id_fkey", "orders_payment_session_id_key"})
    void unrelatedOrUnknownConstraintsAreNotSwallowed(String constraint) {
        validNewCart();
        var failure = conflict(constraint);
        when(orderService.findOrCreateOrder(cart, key)).thenThrow(failure);
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CheckoutException.class, exception -> {
                assertThat(exception.getCause()).isSameAs(failure);
                assertThat(exception.getStage()).isEqualTo(CheckoutStage.ORDER_CREATION);
            });
        verify(orderService).findByUserIdAndIdempotencyKey(userId, key);
        verifyNoInteractions(stripeClient);
    }

    @Test
    void plainIntegrityFailureIsNotSwallowed() {
        validNewCart();
        var failure = new DataIntegrityViolationException("Other database error");
        when(orderService.findOrCreateOrder(cart, key)).thenThrow(failure);
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CheckoutException.class, exception -> {
                assertThat(exception.getCause()).isSameAs(failure);
                assertThat(exception.getStage()).isEqualTo(CheckoutStage.ORDER_CREATION);
            });
        verifyNoInteractions(stripeClient);
    }

    @Test
    void cartFrozenByASameKeyRequestReusesItsOrder() throws Exception {
        validNewCart();
        when(orderService.findByUserIdAndIdempotencyKey(userId, key))
            .thenReturn(Optional.empty(), Optional.of(order));
        when(orderService.findOrCreateOrder(cart, key)).thenThrow(new CartUnavailableException("Cart frozen"));
        success();
        service.startCheckout(userId, key);
        assertThat(params().getClientReferenceId()).isEqualTo(order.getId().toString());
    }

    @Test
    void stockFailureIsNotTreatedAsAFrozenCart() {
        validNewCart();
        var failure = new StockUnavailableException("Cannot buy more than stock");
        when(orderService.findOrCreateOrder(cart, key)).thenThrow(failure);
        assertThatThrownBy(() -> service.startCheckout(userId, key)).isSameAs(failure);
        verifyNoInteractions(stripeClient);
    }

    @Test
    void conflictWithoutRecoverableOrderPreservesOriginalCause() {
        validNewCart();
        var failure = conflict("uk_orders_user_id_idempotency_key");
        when(orderService.findOrCreateOrder(cart, key)).thenThrow(failure);
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CheckoutException.class, exception -> {
                assertThat(exception.getCause()).isSameAs(failure);
                assertThat(exception.getStage()).isEqualTo(CheckoutStage.ORDER_CREATION);
            });
        verifyNoInteractions(stripeClient);
    }

    @Test
    void stripeFailureDoesNotAttachSessionAndKeepsCause() throws Exception {
        existingOrder();
        var failure = new ApiException("Stripe unavailable", "req_test", "api_error", 503, null);
        when(stripeClient.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class)))
            .thenThrow(failure);
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CheckoutException.class, exception -> {
                assertThat(exception.getCause()).isSameAs(failure);
                assertThat(exception.getStage()).isEqualTo(CheckoutStage.SESSION_CREATION);
                assertThat(exception.getOrderId()).isEqualTo(order.getId());
            });
        verify(orderService, never()).attachPaymentSessionId(any(), any());
    }

    @Test
    void retryAfterAttachmentFailureReusesOrderAndStripeParameters() throws Exception {
        existingOrder();
        success();
        var failure = new DataIntegrityViolationException("Attachment failed");
        doThrow(failure).doNothing()
            .when(orderService).attachPaymentSessionId(order.getId(), "cs_test_saved");
        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CheckoutException.class, exception -> {
                assertThat(exception.getCause()).isSameAs(failure);
                assertThat(exception.getStage()).isEqualTo(CheckoutStage.SESSION_ATTACHMENT);
                assertThat(exception.getPaymentSessionId()).isEqualTo("cs_test_saved");
            });
        verify(orderService, never()).restoreStock(any());
        assertThat(service.startCheckout(userId, key)).isEqualTo("https://checkout.stripe.test/session");
        var captured = ArgumentCaptor.forClass(SessionCreateParams.class);
        var options = ArgumentCaptor.forClass(RequestOptions.class);
        verify(stripeClient.v1().checkout().sessions(), times(2)).create(captured.capture(), options.capture());
        assertThat(options.getAllValues()).extracting(RequestOptions::getIdempotencyKey)
            .containsExactly("checkout: " + order.getId(), "checkout: " + order.getId());
        assertThat(captured.getAllValues()).allSatisfy(params -> assertThat(params.getExpiresAt()).isNull());
        assertThat(captured.getAllValues().get(0).toMap()).isEqualTo(captured.getAllValues().get(1).toMap());
        verifyNoInteractions(cartService);
    }

    @Test
    void keepsStockReservedAfterAmbiguousStripeFailure() throws Exception {
        validNewCart();
        when(orderService.findOrCreateOrder(cart, key)).thenReturn(order);
        var failure = new ApiException("Stripe unavailable", "req_test", "api_error", 503, null);
        when(stripeClient.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class)))
            .thenThrow(failure);

        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOf(CheckoutException.class);

        verify(orderService).findOrCreateOrder(cart, key);
        verify(orderService, never()).restoreStock(any());
        verify(orderService, never()).attachPaymentSessionId(any(), any());
    }

    @Test
    void attachmentConflictKeepsStockReservedAndPreservesCause() throws Exception {
        existingOrder();
        success();
        var failure = new IllegalStateException("Order already has another session");
        doThrow(failure).when(orderService).attachPaymentSessionId(order.getId(), "cs_test_saved");

        assertThatThrownBy(() -> service.startCheckout(userId, key))
            .isInstanceOfSatisfying(CheckoutException.class, exception -> {
                assertThat(exception.getCause()).isSameAs(failure);
                assertThat(exception.getStage()).isEqualTo(CheckoutStage.SESSION_ATTACHMENT);
                assertThat(exception.getPaymentSessionId()).isEqualTo("cs_test_saved");
                assertThat(exception.getOrderId()).isEqualTo(order.getId());
            });
        verify(orderService, never()).restoreStock(any());
    }

    @Test
    void checkoutReturnsUsableSessionWithoutExpiringIt() throws Exception {
        existingOrder();
        Session session = success();
        assertThat(service.startCheckout(userId, key)).isEqualTo(session.getUrl());
        verify(session, never()).expire();
        assertThat(params().getExpiresAt()).isNull();
    }

    private void existingOrder() {
        when(orderService.findByUserIdAndIdempotencyKey(userId, key)).thenReturn(Optional.of(order));
    }

    private void newCart() {
        when(orderService.findByUserIdAndIdempotencyKey(userId, key)).thenReturn(Optional.empty());
        when(cartService.getCartByUserIdAndStatus(userId, CartStatus.ACTIVE)).thenReturn(cart);
    }

    private void validNewCart() {
        newCart();
        addCartItem("20.00", 1, 5);
    }

    private Product addCartItem(String price, int quantity, int stock) {
        Product product = Product.builder().id(UUID.randomUUID()).price(new BigDecimal(price)).stock(stock).build();
        cart.addItem(CartItem.builder().product(product).quantity(quantity).build());
        return product;
    }

    private OrderItem snapshot(UUID id, String name, String price, int quantity) {
        return OrderItem.builder().id(id).productName(name).unitPrice(new BigDecimal(price)).quantity(quantity).build();
    }

    private Session success() throws Exception {
        var session = spy(new Session());
        session.setId("cs_test_saved");
        session.setUrl("https://checkout.stripe.test/session");
        // expire() is a separate Stripe HTTP call; never use the network in unit tests.
        lenient().doReturn(session).when(session).expire();
        when(stripeClient.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class)))
            .thenReturn(session);
        return session;
    }

    private SessionCreateParams params() throws Exception {
        var captured = ArgumentCaptor.forClass(SessionCreateParams.class);
        verify(stripeClient.v1().checkout().sessions()).create(captured.capture(), any(RequestOptions.class));
        return captured.getValue();
    }

    private DataIntegrityViolationException conflict(String name) {
        var violation = new ConstraintViolationException("Duplicate", new SQLException("duplicate", "23505"), name);
        return new DataIntegrityViolationException("Insert failed", new RuntimeException("Wrapped", violation));
    }
}
