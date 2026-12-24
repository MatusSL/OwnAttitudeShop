package com.ownattitude.shop.service.order;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.entity.*;
import com.ownattitude.shop.enums.*;
import com.ownattitude.shop.exceptions.CheckoutException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.exceptions.WebhookException;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.repository.*;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.payment.StripePaymentService;
import com.ownattitude.shop.service.product.ProductService;
import com.ownattitude.shop.service.stripeevent.StripeEventService;
import com.ownattitude.shop.service.webhook.StripeWebhookService;
import com.ownattitude.shop.support.SignedStripeEvent;
import com.stripe.StripeClient;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;
import org.flywaydb.core.Flyway;
import org.hibernate.Hibernate;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Real PostgreSQL, real Flyway migrations, real Spring transaction proxies. Never calls Stripe.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"})
@Import({
    OrderService.class,
    StripeEventService.class,
    CartService.class,
    ProductService.class
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OrderServiceIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @Autowired
    private OrderService service;
    @Autowired
    private CartService cartService;
    @Autowired
    private ProductService productService;
    @Autowired
    private StripeEventService stripeEventService;
    @Autowired
    private OrderRepository orders;
    @Autowired
    private UserRepository users;
    @Autowired
    private ProductRepository products;
    @Autowired
    private CartRepository cartRepository;
    @Autowired
    private CartItemRepository cartItemRepository;
    @Autowired
    private ProcessedStripeEventRepository stripeEventRepository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private DataSource dataSource;

    @Test
    void persistsBuyerAndShippingSnapshotWithoutUserOrCart() {
        Order order = Order.builder()
            .total(new BigDecimal("25.00"))
            .currency("eur")
            .idempotencyKey(UUID.randomUUID())
            .buyerName("Buyer Name")
            .buyerEmail("buyer@example.com")
            .buyerPhone("+421900123456")
            .shippingRecipientName("Recipient Name")
            .shippingAddressLine1("Main Street 1")
            .shippingAddressLine2("Apartment 2")
            .shippingCity("Bratislava")
            .shippingState("Bratislavsky kraj")
            .shippingPostalCode("811 01")
            .shippingCountry("SK")
            .build();

        UUID id = orders.saveAndFlush(order).getId();
        Order saved = orders.findById(id).orElseThrow();

        assertThat(saved.getUser()).isNull();
        assertThat(saved.getCart()).isNull();
        assertThat(saved.getBuyerName()).isEqualTo("Buyer Name");
        assertThat(saved.getBuyerEmail()).isEqualTo("buyer@example.com");
        assertThat(saved.getBuyerPhone()).isEqualTo("+421900123456");
        assertThat(saved.getShippingRecipientName()).isEqualTo("Recipient Name");
        assertThat(saved.getShippingAddressLine1()).isEqualTo("Main Street 1");
        assertThat(saved.getShippingAddressLine2()).isEqualTo("Apartment 2");
        assertThat(saved.getShippingCity()).isEqualTo("Bratislava");
        assertThat(saved.getShippingState()).isEqualTo("Bratislavsky kraj");
        assertThat(saved.getShippingPostalCode()).isEqualTo("811 01");
        assertThat(saved.getShippingCountry()).isEqualTo("SK");
    }

    @SuppressWarnings("SqlWithoutWhere")
    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM processed_stripe_events");
        jdbc.update("DELETE FROM order_items");
        jdbc.update("DELETE FROM orders");
        jdbc.update("DELETE FROM cart_items");
        jdbc.update("DELETE FROM carts");
        jdbc.update("DELETE FROM products");
        jdbc.update("DELETE FROM users");
    }

    @Test
    void signedPaidWebhookActuallyPaysTheSavedOrder() {
        Order order = service.findOrCreateOrder(cart(user(), "24.90", 2), UUID.randomUUID());
        service.attachPaymentSessionId(order.getId(), "cs_test_webhook");
        var webhook = new StripeWebhookService(service);
        ReflectionTestUtils.setField(webhook, "stripeSecret", SignedStripeEvent.SECRET);
        String payload = SignedStripeEvent.checkout("evt_test_full_payment", "checkout.session.completed",
            order.getId().toString(), 4980, "paid").toString();

        webhook.handleWebhook(payload, SignedStripeEvent.signature(payload));

        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_stripe_events WHERE event_id=?",
            Long.class, "evt_test_full_payment")).isEqualTo(1);
    }

    @Test
    void reservationMustDeductEveryOrderLineForTheSameProductAndPaymentMustNotDeductAgain() {
        Cart cart = cart(user(), "10.00", 2);
        UUID productId = cart.getItems().getFirst().getProduct().getId();
        Order order = unreservedOrder(cart, 2, 3);

        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            cartService.freezeForCheckout(cart.getId());
            productService.reserveStock(order);
            orders.saveAndFlush(order);
        });

        assertThat(products.findById(productId).orElseThrow().getStock())
            .as("Reserve all 5 units before accepting payment")
            .isEqualTo(95);
        service.attachPaymentSessionId(order.getId(), "cs_test_stock_lines");

        service.applyCheckout(paidData(order, "evt_test_stock_lines", "cs_test_stock_lines"), CheckoutOutcome.PAID);

        assertThat(products.findById(productId).orElseThrow().getStock())
            .as("Payment must not deduct the already reserved 5 units again")
            .isEqualTo(95);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void reservationMustRejectCombinedQuantityAboveStockAndRollBackCheckout() {
        Cart cart = cart(user(), "10.00", 2);
        UUID productId = cart.getItems().getFirst().getProduct().getId();
        Order order = unreservedOrder(cart, 2, 3);
        jdbc.update("UPDATE products SET stock=4 WHERE id=?", productId);

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            cartService.freezeForCheckout(cart.getId());
            productService.reserveStock(order);
            orders.saveAndFlush(order);
        }))
            .as("Each line fits separately, but together they exceed available stock")
            .isInstanceOf(IllegalStateException.class);

        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(4);
        assertThat(orders.count()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_items", Long.class)).isZero();
        assertThat(cartRepository.findById(cart.getId()).orElseThrow().getStatus()).isEqualTo(CartStatus.ACTIVE);
    }


    @Test
    void stockLockMustNotOverwriteACommittedChangeWithAnAlreadyLoadedStockValue() {
        Cart cart = cart(user(), "10.00", 2);
        UUID productId = cart.getItems().getFirst().getProduct().getId();
        Order order = unreservedOrder(cart, 2);

        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            // Products can already be managed, including through order.items.product.
            Product alreadyLoaded = products.findById(productId).orElseThrow();
            assertThat(alreadyLoaded.getStock()).isEqualTo(100);

            TransactionTemplate otherPurchase = new TransactionTemplate(transactionManager);
            otherPurchase.setPropagationBehavior(Propagation.REQUIRES_NEW.value());
            otherPurchase.executeWithoutResult(other ->
                jdbc.update("UPDATE products SET stock=90 WHERE id=?", productId));

            assertThat(alreadyLoaded.getStock())
                .as("This persistence context still holds the stale value before reservation")
                .isEqualTo(100);
            productService.reserveStock(order);
        });

        assertThat(products.findById(productId).orElseThrow().getStock())
            .as("Preserve the other purchase's 10 units, then deduct this order's 2 units")
            .isEqualTo(88);
    }

    // Builds snapshots without calling findOrCreateOrder, which already reserves stock.
    private Order unreservedOrder(Cart cart, int... quantities) {
        Product product = cart.getItems().getFirst().getProduct();
        Order order = Order.builder().user(cart.getUser()).cart(cart)
            .idempotencyKey(UUID.randomUUID()).currency("eur").total(BigDecimal.ZERO).build();
        for (int quantity : quantities) {
            order.addItem(OrderItem.builder().product(product).productName(product.getName())
                .unitPrice(product.getPrice()).quantity(quantity).build());
            order.setTotal(order.getTotal().add(product.getPrice().multiply(BigDecimal.valueOf(quantity))));
        }
        return order;
    }

    @Test
    void cartExpiresAfterUnsuccessfulCheckout() {
        Cart cart = cart(user(), "10.00", 2);
        UUID userId = cart.getUser().getId();
        UUID productId = cart.getItems().getFirst().getProduct().getId();
        Order order = service.findOrCreateOrder(cart, UUID.randomUUID());

        String paymentSessionId = "test-session-payment-id";
        order.setPaymentSessionId(paymentSessionId);
        orders.saveAndFlush(order);

        var data = StripeWebhookData.builder()
            .sessionId(paymentSessionId)
            .eventId("test-event")
            .clientReferenceId(order.getId().toString())
            .amount(new BigDecimal("20.00"))
            .currency("eur")
            .build();

        service.applyCheckout(data, CheckoutOutcome.UNSUCCESSFUL);

        Optional<Cart> optionalCart = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE);
        assertThat(optionalCart).isPresent();

        Cart cart1 = optionalCart.get();
        assertThat(cart1.getId()).isEqualTo(cart.getId());
        assertThat(cart1.getItems()).hasSize(1);
        assertThat(cart1.getItems().getFirst().getQuantity()).isEqualTo(2);

        Product product = cart1.getItems().getFirst().getProduct();
        assertThat(product.getId()).isEqualTo(productId);
        assertThat(product.getStock()).isEqualTo(100);

        Order order1 = service.findByUserIdAndIdempotencyKey(userId, order.getIdempotencyKey()).orElseThrow();
        assertThat(order1.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order1.getItems().getFirst().getQuantity()).isEqualTo(2);
    }

    @Test
    void cancelledCheckoutLeavesTheNewActiveCartUnchanged() {
        Cart oldCart = cart(user(), "10.00", 2);
        UUID userId = oldCart.getUser().getId();
        UUID productId = oldCart.getItems().getFirst().getProduct().getId();
        Order order = service.findOrCreateOrder(oldCart, UUID.randomUUID());
        service.attachPaymentSessionId(order.getId(), "cs_test_new_cart");

        // The old cart is frozen, so this starts a new active cart.
        cartService.addToCart(userId, productId, 1);
        UUID newCartId = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE).orElseThrow().getId();

        service.applyCheckout(paidData(order, "evt_test_new_cart", "cs_test_new_cart"), CheckoutOutcome.UNSUCCESSFUL);

        Cart activeCart = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE).orElseThrow();
        assertThat(activeCart.getId()).isEqualTo(newCartId);
        assertThat(activeCart.getItems()).hasSize(1);
        assertThat(activeCart.getItems().getFirst().getProduct().getId()).isEqualTo(productId);
        assertThat(activeCart.getItems().getFirst().getQuantity()).isEqualTo(1);

        assertThat(cartRepository.findById(oldCart.getId()).orElseThrow().getStatus()).isEqualTo(CartStatus.ABANDONED);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(100);
    }

    @Test
    void cancelledCheckoutReplacesAnEmptyNewCartWithTheOldOne() {
        Cart oldCart = cart(user(), "10.00", 2);
        UUID userId = oldCart.getUser().getId();
        UUID productId = oldCart.getItems().getFirst().getProduct().getId();
        Order order = service.findOrCreateOrder(oldCart, UUID.randomUUID());
        service.attachPaymentSessionId(order.getId(), "cs_test_empty_cart");

        cartService.addToCart(userId, productId, 1);
        cartService.removeFromCart(userId, productId);
        UUID emptyCartId = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE).orElseThrow().getId();

        // Another customer's active cart must not be involved.
        Cart otherCart = cart(user(), "10.00", 1);

        service.applyCheckout(paidData(order, "evt_test_empty_cart", "cs_test_empty_cart"), CheckoutOutcome.UNSUCCESSFUL);

        Cart activeCart = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE).orElseThrow();
        assertThat(activeCart.getId()).isEqualTo(oldCart.getId());
        assertThat(activeCart.getItems().getFirst().getQuantity()).isEqualTo(2);
        assertThat(cartRepository.findById(emptyCartId).orElseThrow().getStatus()).isEqualTo(CartStatus.ABANDONED);
        assertThat(cartRepository.findById(otherCart.getId()).orElseThrow().getStatus()).isEqualTo(CartStatus.ACTIVE);
    }

    @Test
    void cancelledOrderMustNotReopenACartAlreadyPaidThroughAnotherOrder() {
        Cart cart = cart(user(), "10.00", 2);
        Order paidOrder = service.findOrCreateOrder(cart, UUID.randomUUID());
        // Saved directly: checkout now refuses a second order for a frozen cart, but older data may contain one.
        Order cancelledOrder = orders.saveAndFlush(unreservedOrder(cart, 2));
        service.attachPaymentSessionId(paidOrder.getId(), "cs_test_paid");
        service.attachPaymentSessionId(cancelledOrder.getId(), "cs_test_cancelled");

        service.applyCheckout(paidData(paidOrder, "evt_test_paid", "cs_test_paid"), CheckoutOutcome.PAID);
        service.applyCheckout(paidData(cancelledOrder, "evt_test_cancelled", "cs_test_cancelled"), CheckoutOutcome.UNSUCCESSFUL);

        assertThat(cartRepository.findById(cart.getId()).orElseThrow().getStatus()).isEqualTo(CartStatus.CHECKED_OUT);
    }

    @Test
    void cancellationRacingAPaymentForTheSameCartKeepsItCheckedOut() throws Exception {
        Cart cart = cart(user(), "10.00", 2);
        Order paidOrder = service.findOrCreateOrder(cart, UUID.randomUUID());
        // Saved directly: checkout now refuses a second order for a frozen cart, but older data may contain one.
        Order cancelledOrder = orders.saveAndFlush(unreservedOrder(cart, 2));
        service.attachPaymentSessionId(paidOrder.getId(), "cs_race_paid");
        service.attachPaymentSessionId(cancelledOrder.getId(), "cs_race_cancelled");

        runSecondWhileFirstIsUncommitted(
            () -> {
                service.applyCheckout(paidData(paidOrder, "evt_race_paid", "cs_race_paid"), CheckoutOutcome.PAID);
                cartRepository.flush();
            },
            () -> service.applyCheckout(paidData(cancelledOrder, "evt_race_cancelled", "cs_race_cancelled"), CheckoutOutcome.UNSUCCESSFUL));

        assertThat(cartRepository.findById(cart.getId()).orElseThrow().getStatus()).isEqualTo(CartStatus.CHECKED_OUT);
    }

    @Test
    void addToCartThatStartsFirstMakesTheCancellationWaitAndKeepsTheNewCart() throws Exception {
        Cart oldCart = cart(user(), "10.00", 2);
        UUID userId = oldCart.getUser().getId();
        UUID productId = oldCart.getItems().getFirst().getProduct().getId();
        Order order = service.findOrCreateOrder(oldCart, UUID.randomUUID());
        service.attachPaymentSessionId(order.getId(), "cs_test_add_first");

        runSecondWhileFirstIsUncommitted(
            () -> cartService.addToCart(userId, productId, 1),
            () -> service.applyCheckout(paidData(order, "evt_test_add_first", "cs_test_add_first"), CheckoutOutcome.UNSUCCESSFUL));

        Cart activeCart = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE).orElseThrow();
        assertThat(activeCart.getId()).isNotEqualTo(oldCart.getId());
        assertThat(activeCart.getItems().getFirst().getQuantity()).isEqualTo(1);
        assertThat(cartRepository.findById(oldCart.getId()).orElseThrow().getStatus()).isEqualTo(CartStatus.ABANDONED);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void addToCartDuringACancellationWaitsAndUsesTheRestoredCart() throws Exception {
        Cart oldCart = cart(user(), "10.00", 2);
        UUID userId = oldCart.getUser().getId();
        UUID productId = oldCart.getItems().getFirst().getProduct().getId();
        Order order = service.findOrCreateOrder(oldCart, UUID.randomUUID());
        service.attachPaymentSessionId(order.getId(), "cs_test_cancel_first");

        runSecondWhileFirstIsUncommitted(
            () -> service.applyCheckout(paidData(order, "evt_test_cancel_first", "cs_test_cancel_first"), CheckoutOutcome.UNSUCCESSFUL),
            () -> cartService.addToCart(userId, productId, 1));

        Cart activeCart = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE).orElseThrow();
        assertThat(activeCart.getId()).isEqualTo(oldCart.getId());
        assertThat(activeCart.getItems()).hasSize(1);
        assertThat(activeCart.getItems().getFirst().getQuantity()).isEqualTo(3);
        assertThat(cartRepository.findAllByUserId(userId)).hasSize(1);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELLED);
    }

    // Keeps the first transaction open until PostgreSQL reports the second one waiting for its lock.
    private void runSecondWhileFirstIsUncommitted(Runnable first, Runnable second) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<?> secondResult = new TransactionTemplate(transactionManager).execute(tx -> {
                first.run();
                Future<?> running = executor.submit(second);
                awaitLockWait(running);
                return running;
            });
            secondResult.get(10, TimeUnit.SECONDS);
        }
    }

    private void awaitLockWait(Future<?> running) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Long.class) == 0) {
            assertThat(running.isDone()).as("The second transaction must wait for the first").isFalse();
            assertThat(System.nanoTime()).as("Timed out waiting for the second transaction to block").isLessThan(deadline);
            try {
                Thread.sleep(20);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
    }

    @Test
    void itemsAddedAfterTheOrderSnapshotMustRemainAvailableInTheActiveCart() {
        Cart cart = cart(user(), "10.00", 2);
        UUID userId = cart.getUser().getId();
        UUID productId = cart.getItems().getFirst().getProduct().getId();
        Order order = service.findOrCreateOrder(cart, UUID.randomUUID());
        service.attachPaymentSessionId(order.getId(), "cs_test_cart_changed");

        // The user keeps shopping in another tab while Stripe Checkout is open.
        cartService.addToCart(userId, productId, 1);
        service.applyCheckout(paidData(order, "evt_test_cart_changed", "cs_test_cart_changed"), CheckoutOutcome.PAID);

        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(98);
        var activeCart = cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE);
        assertThat(activeCart)
            .as("The extra unpaid unit must remain accessible for a future checkout")
            .isPresent();
        assertThat(activeCart.orElseThrow().getItems().stream()
            .filter(item -> item.getProduct().getId().equals(productId))
            .mapToInt(CartItem::getQuantity).sum()).isEqualTo(1);
    }

    private StripeWebhookData paidData(Order order, String eventId, String sessionId) {
        return StripeWebhookData.builder().eventId(eventId).sessionId(sessionId)
            .clientReferenceId(order.getId().toString()).amount(order.getTotal())
            .currency(order.getCurrency()).build();
    }

    @Test
    void orderSnapshotsTheLockedCartRatherThanAnEarlierDetachedCopy() {
        Cart cart = cart(user(), "10.00", 2);
        cartService.addToCart(cart.getUser().getId(), cart.getItems().getFirst().getProduct().getId(), 1);

        Order order = service.findOrCreateOrder(cart, UUID.randomUUID());

        assertThat(order.getItems().getFirst().getQuantity()).isEqualTo(3);
        assertThat(order.getTotal()).isEqualByComparingTo("30.00");
        assertThat(cartRepository.findById(cart.getId()).orElseThrow().getStatus())
            .isEqualTo(CartStatus.CHECKOUT_PENDING);
    }

    @Test
    void legacyOrderWithoutCartStillCompletesAndAttachmentCannotUndoPayment() {
        Cart cart = cart(user(), "10.00", 2);
        UUID productId = cart.getItems().getFirst().getProduct().getId();
        Order order = service.findOrCreateOrder(cart, UUID.randomUUID());
        service.attachPaymentSessionId(order.getId(), "cs_test_legacy");
        jdbc.update("UPDATE orders SET cart_id=NULL WHERE id=?", order.getId());

        service.applyCheckout(paidData(order, "evt_test_legacy", "cs_test_legacy"), CheckoutOutcome.PAID);
        service.attachPaymentSessionId(order.getId(), "cs_test_legacy");
        service.applyCheckout(paidData(order, "evt_test_legacy_second", "cs_test_legacy"), CheckoutOutcome.PAID);

        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(98);
        assertThat(cartRepository.findById(cart.getId()).orElseThrow().getStatus())
            .isEqualTo(CartStatus.CHECKOUT_PENDING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"amount", "session", "currency"})
    void rejectedPaymentMustNotPermanentlyConsumeEvent(String mismatch) {
        Order order = service.findOrCreateOrder(cart(user(), "10.00", 1), UUID.randomUUID());
        service.attachPaymentSessionId(order.getId(), "cs_test_webhook");
        var data = StripeWebhookData.builder().eventId("evt_test_mismatch_" + mismatch)
            .clientReferenceId(order.getId().toString()).sessionId("cs_test_webhook")
            .amount(new BigDecimal("10.00")).currency("eur").build();
        switch (mismatch) {
            case "amount" -> data.setAmount(new BigDecimal("9.99"));
            case "session" -> data.setSessionId("cs_test_unrelated");
            case "currency" -> data.setCurrency("usd");
        }
        assertThatThrownBy(() -> service.applyCheckout(data, CheckoutOutcome.PAID))
            .isInstanceOfSatisfying(WebhookException.class,
                failure -> assertThat(failure.getStage()).isEqualTo(WebhookStage.ORDER_VERIFICATION));
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_stripe_events WHERE event_id=?",
            Long.class, data.getEventId())).isZero();
    }

    @Test
    void webhookArrivingBeforeSessionAttachmentCanSucceedOnRedelivery() {
        Order order = service.findOrCreateOrder(cart(user(), "10.00", 1), UUID.randomUUID());
        var data = StripeWebhookData.builder().eventId("evt_test_early_delivery")
            .clientReferenceId(order.getId().toString()).sessionId("cs_test_webhook")
            .amount(new BigDecimal("10.00")).currency("eur").build();
        assertThatThrownBy(() -> service.applyCheckout(data, CheckoutOutcome.PAID))
            .isInstanceOfSatisfying(WebhookException.class,
                failure -> assertThat(failure.getStage()).isEqualTo(WebhookStage.ORDER_VERIFICATION));
        service.attachPaymentSessionId(order.getId(), "cs_test_webhook");
        service.applyCheckout(data, CheckoutOutcome.PAID);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void missingOrderRollsBackStripeEventClaim() {
        var data = StripeWebhookData.builder().eventId("evt_test_missing_order")
            .clientReferenceId(UUID.randomUUID().toString()).build();
        assertThatThrownBy(() -> service.applyCheckout(data, CheckoutOutcome.PAID))
            .isInstanceOf(WebhookException.class)
            .hasCauseInstanceOf(ResourceNotFoundException.class);
        assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM processed_stripe_events WHERE event_id=?", Long.class, data.getEventId()))
            .isZero();
    }

    @Test
    void savesOrderAndItemsAtomicallyWithGeneratedIdsAndSnapshots() {
        Cart cart = cart(user(), "24.90", 12);
        UUID key = UUID.randomUUID();
        Order saved = service.findOrCreateOrder(cart, key);
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getItems()).hasSize(1);
        assertThat(saved.getItems().getFirst().getId()).isNotNull();
        assertThat(saved.getTotal()).isEqualByComparingTo("298.80");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_items WHERE order_id=?", Long.class, saved.getId())).isEqualTo(1);
        Product liveProduct = cart.getItems().getFirst().getProduct();
        liveProduct.setName("New name");
        liveProduct.setPrice(new BigDecimal("99.99"));
        products.saveAndFlush(liveProduct);
        Order reloaded = service.findByUserIdAndIdempotencyKey(cart.getUser().getId(), key).orElseThrow();
        assertThat(reloaded.getItems().getFirst().getProductName()).isEqualTo("Test shirt");
        assertThat(reloaded.getItems().getFirst().getUnitPrice()).isEqualByComparingTo("24.90");
    }

    @Test
    void repeatedKeyReturnsSameOrderWithoutExtraRows() {
        Cart cart = cart(user(), "24.90", 1);
        UUID key = UUID.randomUUID();
        UUID first = service.findOrCreateOrder(cart, key).getId();
        cart.getItems().clear();
        assertThat(service.findOrCreateOrder(cart, key).getId()).isEqualTo(first);
        assertThat(orders.count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_items", Long.class)).isEqualTo(1);
    }

    @Test
    void sameKeyForDifferentUsersCreatesIndependentOrders() {
        UUID key = UUID.randomUUID();
        Cart first = cart(user(), "10.00", 1);
        Cart second = cart(user(), "20.00", 1);
        UUID firstId = service.findOrCreateOrder(first, key).getId();
        UUID secondId = service.findOrCreateOrder(second, key).getId();
        assertThat(firstId).isNotEqualTo(secondId);
        assertThat(service.findByUserIdAndIdempotencyKey(first.getUser().getId(), key).orElseThrow().getId()).isEqualTo(firstId);
        assertThat(service.findByUserIdAndIdempotencyKey(second.getUser().getId(), key).orElseThrow().getId()).isEqualTo(secondId);
    }

    @Test
    void simultaneousCheckoutsWithDifferentKeysCreateOnlyOneOrderForTheCart() throws Exception {
        Cart cart = cart(user(), "24.90", 2);
        UUID userId = cart.getUser().getId();
        UUID productId = cart.getItems().getFirst().getProduct().getId();

        // Both tabs must read the ACTIVE cart before either is allowed to freeze it.
        var barrier = new CyclicBarrier(2);
        CartService cartServiceWithControlledTiming = mock(CartService.class,
            org.mockito.AdditionalAnswers.delegatesTo(cartService));
        doAnswer(call -> {
            Cart active = cartService.getCartByUserIdAndStatus(userId, CartStatus.ACTIVE);
            await(barrier);
            return active;
        }).when(cartServiceWithControlledTiming).getCartByUserIdAndStatus(userId, CartStatus.ACTIVE);

        var stripe = mock(StripeClient.class, RETURNS_DEEP_STUBS);
        Session session = new Session();
        session.setId("cs_test_two_tabs");
        session.setUrl("https://checkout.stripe.test/two-tabs");
        when(stripe.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class)))
            .thenReturn(session);
        var payment = new StripePaymentService(stripe, cartServiceWithControlledTiming, service);
        ReflectionTestUtils.setField(payment, "successUrl", "https://shop.example/success");
        ReflectionTestUtils.setField(payment, "cancelUrl", "https://shop.example/cancel");

        List<String> urls = new ArrayList<>();
        List<Throwable> failures = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            try {
                var tabs = List.of(
                    pool.submit(() -> payment.startCheckout(userId, UUID.randomUUID())),
                    pool.submit(() -> payment.startCheckout(userId, UUID.randomUUID())));
                for (var tab : tabs) {
                    try {
                        urls.add(tab.get(15, TimeUnit.SECONDS));
                    } catch (ExecutionException failure) {
                        failures.add(failure.getCause());
                    }
                }
            } finally {
                pool.shutdownNow();
            }
        }

        assertThat(urls).containsExactly("https://checkout.stripe.test/two-tabs");
        assertThat(failures).singleElement().isInstanceOf(CheckoutException.class);
        assertThat(orders.count()).isEqualTo(1);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(98);
    }

    @Test
    void lookupItemsRemainUsableAfterTransactionCloses() {
        Cart cart = cart(user(), "10.00", 2);
        UUID key = UUID.randomUUID();
        service.findOrCreateOrder(cart, key);
        Order detached = service.findByUserIdAndIdempotencyKey(cart.getUser().getId(), key).orElseThrow();
        assertThat(Hibernate.isInitialized(detached.getItems())).isTrue();
        assertThat(detached.getItems().getFirst().getUnitPrice()).isEqualByComparingTo("10.00");
    }

    @Test
    void attachmentIsCommittedAndDuplicateSessionRollsBackOnlySecondAttachment() {
        Cart cart = cart(user(), "10.00", 1);
        Order first = service.findOrCreateOrder(cart, UUID.randomUUID());
        Order second = orders.saveAndFlush(unreservedOrder(cart, 1));
        service.attachPaymentSessionId(first.getId(), "cs_test_unique");
        assertThatThrownBy(() -> service.attachPaymentSessionId(second.getId(), "cs_test_unique"))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(orders.findById(first.getId()).orElseThrow().getPaymentSessionId()).isEqualTo("cs_test_unique");
        assertThat(orders.findById(second.getId()).orElseThrow().getPaymentSessionId()).isNull();
    }

    @Test
    void itemValidationFailureRollsBackOrderAndAllItems() {
        Cart cart = cart(user(), "10.00", 1);
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            Order order = service.findOrCreateOrder(cart, UUID.randomUUID());
            OrderItem first = order.getItems().getFirst();
            order.addItem(OrderItem.builder().product(first.getProduct()).productName(first.getProductName())
                .unitPrice(first.getUnitPrice()).quantity(0).build());
            orders.saveAndFlush(order);
        })).isInstanceOf(RuntimeException.class);
        assertThat(orders.count()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_items", Long.class)).isZero();
        assertThat(cartRepository.findById(cart.getId()).orElseThrow().getStatus()).isEqualTo(CartStatus.ACTIVE);
    }

    @Test
    void userHistoryFiltersStatusAndOwnerWhileAdminIncludesAllStatuses() {
        User first = user();
        User second = user();
        Cart firstCart = cart(first, "10.00", 1);
        Cart secondCart = cart(second, "20.00", 1);
        Order paid = service.findOrCreateOrder(firstCart, UUID.randomUUID());
        Order pending = orders.saveAndFlush(unreservedOrder(firstCart, 1));
        Order cancelled = orders.saveAndFlush(unreservedOrder(firstCart, 1));
        Order otherUsersPaid = service.findOrCreateOrder(secondCart, UUID.randomUUID());
        status(paid, OrderStatus.PAID);
        status(cancelled, OrderStatus.CANCELLED);
        status(otherUsersPaid, OrderStatus.PAID);
        var history = service.getAllOrdersByUserId(first.getId(), PageRequest.of(0, 20));
        assertThat(history.getContent()).extracting(OrderDto::getId).containsExactly(paid.getId());
        assertThat(history.getTotalElements()).isEqualTo(1);
        assertThat(service.getAllOrders(PageRequest.of(0, 20)).getContent()).extracting(OrderDto::getId)
            .containsExactlyInAnyOrder(paid.getId(), pending.getId(), cancelled.getId(), otherUsersPaid.getId());
    }

    @Test
    void paginationCountsOrdersRatherThanJoinedItemRowsAndBreaksTimestampTies() {
        Cart cart = cart(user(), "10.00", 1);
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Order saved = orders.saveAndFlush(unreservedOrder(cart, 1, 2));
            status(saved, OrderStatus.PAID);
            ids.add(saved.getId());
        }
        //noinspection SqlWithoutWhere
        jdbc.update("UPDATE orders SET created_at = TIMESTAMPTZ '2026-01-01 00:00:00+00'");
        // PostgreSQL UUID order is unsigned byte order, unlike UUID.compareTo for negative high bits.
        ids.sort(Comparator.comparing(UUID::toString).reversed());
        var first = service.getAllOrdersByUserId(cart.getUser().getId(), PageRequest.of(0, 2));
        var second = service.getAllOrdersByUserId(cart.getUser().getId(), PageRequest.of(1, 2));
        assertThat(first.getContent()).extracting(OrderDto::getId).containsExactlyElementsOf(ids.subList(0, 2));
        assertThat(second.getContent()).extracting(OrderDto::getId).containsExactlyElementsOf(ids.subList(2, 4));
        assertThat(first.getTotalElements()).isEqualTo(5);
        assertThat(first.getTotalPages()).isEqualTo(3);
        assertThat(first.getContent()).allSatisfy(dto -> assertThat(dto.getItems()).hasSize(2));
    }

    @Test
    void duplicateInsertReportsNamedConstraintAndCanBeReadAfterRollback() {
        Cart cart = cart(user(), "10.00", 1);
        UUID key = UUID.randomUUID();
        Order existing = service.findOrCreateOrder(cart, key);
        var duplicate = Order.builder().user(cart.getUser()).idempotencyKey(key)
            .total(new BigDecimal("10.00")).currency("eur").build();
        assertThatThrownBy(() -> orders.saveAndFlush(duplicate))
            .isInstanceOf(DataIntegrityViolationException.class)
            .satisfies(failure -> assertThat(constraintName(failure)).isEqualTo("uk_orders_user_id_idempotency_key"));
        assertThat(service.findByUserIdAndIdempotencyKey(cart.getUser().getId(), key).orElseThrow().getId())
            .isEqualTo(existing.getId());
    }

    @Test
    void missingIdempotencyKeyIsRejectedByDatabase() {
        User user = user();
        assertThatThrownBy(() -> orders.saveAndFlush(Order.builder().user(user)
            .total(new BigDecimal("10.00")).currency("eur").build()))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(orders.count()).isZero();
    }

    @Test
    void v8MigrationBackfillsLegacyOrdersAndRequiresKeysForFutureInserts() throws Exception {
        String schema = "migration_test_" + UUID.randomUUID().toString().replace("-", "");
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .target("7").load().migrate();
            UUID userId = UUID.randomUUID();
            UUID firstId = UUID.randomUUID();
            UUID secondId = UUID.randomUUID();
            try (var connection = java.sql.DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement()) {
                statement.execute("SET search_path TO " + schema);
                statement.executeUpdate("INSERT INTO users (id, display_name, password_hash, email) VALUES ('"
                    + userId + "', 'Legacy user', 'test-only', 'legacy@example.com')");
                for (UUID id : List.of(firstId, secondId)) {
                    statement.executeUpdate("INSERT INTO orders (id, user_id, total, currency) VALUES ('"
                        + id + "', '" + userId + "', 10.00, 'eur')");
                }
            }
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema).load().migrate();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".orders", Long.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(DISTINCT idempotency_key) FROM " + schema + ".orders", Long.class))
                .isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT is_nullable FROM information_schema.columns WHERE table_schema=? "
                + "AND table_name='orders' AND column_name='idempotency_key'", String.class, schema)).isEqualTo("NO");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.table_constraints WHERE table_schema=? "
                + "AND table_name='orders' AND constraint_name='uk_orders_user_id_idempotency_key'", Long.class, schema))
                .isEqualTo(1);
        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void simultaneousDatabaseInsertsHaveOneWinnerAndLoserCanReloadIt() throws Exception {
        User user = user();
        UUID key = UUID.randomUUID();
        CyclicBarrier barrier = new CyclicBarrier(2);
        Callable<UUID> attempt = () -> {
            try {
                return new TransactionTemplate(transactionManager).execute(tx -> {
                    assertThat(orders.findByUser_IdAndIdempotencyKey(user.getId(), key)).isEmpty();
                    await(barrier);
                    return orders.saveAndFlush(Order.builder().user(user).idempotencyKey(key)
                        .total(new BigDecimal("10.00")).currency("eur").build()).getId();
                });
            } catch (DataIntegrityViolationException failure) {
                assertThat(constraintName(failure)).isEqualTo("uk_orders_user_id_idempotency_key");
                return service.findByUserIdAndIdempotencyKey(user.getId(), key).orElseThrow().getId();
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            try {
                var first = pool.submit(attempt);
                var second = pool.submit(attempt);
                assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo(second.get(15, TimeUnit.SECONDS));
                assertThat(orders.count()).isEqualTo(1);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void simultaneousCheckoutRequestsReturnOneOrderAndOneSessionReference() throws Exception {
        Cart cart = cart(user(), "24.90", 2);
        UUID key = UUID.randomUUID();
        var cartService = mock(CartService.class);
        // Both initial order lookups must finish before either is allowed to create an order.
        var barrier = new CyclicBarrier(2);
        when(cartService.getCartByUserIdAndStatus(cart.getUser().getId(), CartStatus.ACTIVE)).thenAnswer(call -> {
            await(barrier);
            return cart;
        });
        var stripe = mock(StripeClient.class, RETURNS_DEEP_STUBS);
        var requestedOrderIds = new ConcurrentLinkedQueue<String>();
        Session existingSession = new Session();
        existingSession.setId("cs_test_concurrent");
        existingSession.setStatus("open");
        existingSession.setUrl("https://checkout.stripe.test/concurrent");
        when(stripe.v1().checkout().sessions().retrieve("cs_test_concurrent")).thenReturn(existingSession);
        when(stripe.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class)))
            .thenAnswer(call -> {
                SessionCreateParams params = call.getArgument(0);
                requestedOrderIds.add(params.getClientReferenceId());
                Session session = new Session();
                session.setId("cs_test_concurrent");
                session.setUrl("https://checkout.stripe.test/concurrent");
                return session;
            });
        var payment = new StripePaymentService(stripe, cartService, service);
        ReflectionTestUtils.setField(payment, "successUrl", "https://shop.example/success");
        ReflectionTestUtils.setField(payment, "cancelUrl", "https://shop.example/cancel");
        try (var pool = Executors.newFixedThreadPool(2)) {
            try {
                var first = pool.submit(() -> payment.startCheckout(cart.getUser().getId(), key));
                var second = pool.submit(() -> payment.startCheckout(cart.getUser().getId(), key));
                assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo("https://checkout.stripe.test/concurrent");
                assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo("https://checkout.stripe.test/concurrent");
            } finally {
                pool.shutdownNow();
            }
        }
        assertThat(orders.count()).isEqualTo(1);
        assertThat(requestedOrderIds).hasSizeBetween(1, 2).containsOnly(orders.findAll().getFirst().getId().toString());
        assertThat(orders.findAll().getFirst().getPaymentSessionId()).isEqualTo("cs_test_concurrent");
    }

    @Test
    void sameKeyRetryMustReuseOrderWhenTheOriginalCartHasJustBeenFrozen() throws Exception {
        Cart originalCart = cart(user(), "24.90", 2);
        UUID userId = originalCart.getUser().getId();
        UUID sameIdempotencyKey = UUID.randomUUID();
        String checkoutUrl = "https://checkout.stripe.test/same-key-retry";

        var retryReachedCartLookup = new CountDownLatch(1);
        var allowRetryToLoadCart = new CountDownLatch(1);
        var pauseFirstCartLookup = new AtomicBoolean(true);

        // Keep the real cart/database behavior. This wrapper only controls timing:
        // pause B AFTER its order lookup returned empty, BEFORE it loads the cart.
        CartService cartServiceWithControlledTiming = mock(CartService.class,
            org.mockito.AdditionalAnswers.delegatesTo(cartService));
        doAnswer(call -> {
            if (pauseFirstCartLookup.getAndSet(false)) {
                retryReachedCartLookup.countDown();
                assertThat(allowRetryToLoadCart.await(10, TimeUnit.SECONDS))
                    .as("Request A must finish before request B resumes its cart lookup")
                    .isTrue();
            }
            return cartService.getCartByUserIdAndStatus(userId, CartStatus.ACTIVE);
        }).when(cartServiceWithControlledTiming).getCartByUserIdAndStatus(userId, CartStatus.ACTIVE);

        // Stripe is the only external dependency; no real payment request is sent.
        var stripe = mock(StripeClient.class, RETURNS_DEEP_STUBS);
        Session session = new Session();
        session.setId("cs_test_same_key_retry");
        session.setStatus("open");
        session.setUrl(checkoutUrl);
        when(stripe.v1().checkout().sessions().retrieve("cs_test_same_key_retry")).thenReturn(session);
        when(stripe.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class)))
            .thenReturn(session);
        var payment = new StripePaymentService(stripe, cartServiceWithControlledTiming, service);
        ReflectionTestUtils.setField(payment, "successUrl", "https://shop.example/success");
        ReflectionTestUtils.setField(payment, "cancelUrl", "https://shop.example/cancel");

        try (var executor = Executors.newSingleThreadExecutor()) {
            try {
                // 1. B finds no order yet, then pauses immediately before loading ACTIVE cart.
                Future<String> requestB = executor.submit(() -> payment.startCheckout(userId, sameIdempotencyKey));
                assertThat(retryReachedCartLookup.await(10, TimeUnit.SECONDS))
                    .as("Request B must have completed its initial empty order lookup")
                    .isTrue();

                // 2. A uses the SAME key and completes: order saved, cart frozen, session attached.
                assertThat(payment.startCheckout(userId, sameIdempotencyKey)).isEqualTo(checkoutUrl);
                assertThat(orders.count()).isEqualTo(1);
                assertThat(cartRepository.findById(originalCart.getId()).orElseThrow().getStatus())
                    .isEqualTo(CartStatus.CHECKOUT_PENDING);
                assertThat(cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE)).isEmpty();

                // 3. B resumes. Its earlier "no order" result is now stale.
                // Correct: recheck the key and reuse A's order/session.
                // Current bug: demand an ACTIVE cart and throw "Active cart not found".
                allowRetryToLoadCart.countDown();
                assertThatCode(() -> requestB.get(10, TimeUnit.SECONDS))
                    .as("Same-key retry must reuse A's existing order, even though A froze the cart")
                    .doesNotThrowAnyException();
                assertThat(requestB.get()).isEqualTo(checkoutUrl);
                assertThat(orders.count()).isEqualTo(1);
            } finally {
                allowRetryToLoadCart.countDown();
                executor.shutdownNow();
            }
        }
    }

    private User user() {
        return users.saveAndFlush(User.builder().displayName("Test customer").email(UUID.randomUUID() + "@example.com")
            .passwordHash("test-only").role(Role.USER).build());
    }

    private Cart cart(User user, String price, int quantity) {
        Product product = products.saveAndFlush(Product.builder().name("Test shirt").price(new BigDecimal(price))
            .size(ProductSize.MEDIUM).weight(new BigDecimal("0.30")).stock(100).description("Test product")
            .category(ProductCategory.TSHIRT).build());
        Cart cart = Cart.builder().user(user).build();
        cart.addItem(CartItem.builder().product(product).quantity(quantity).build());
        return cartRepository.saveAndFlush(cart);
    }

    private void status(Order order, OrderStatus status) {
        jdbc.update("UPDATE orders SET status=?::order_status WHERE id=?", status.name(), order.getId());
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new IllegalStateException("Concurrent test did not reach its synchronization point", failure);
        }
    }

    private String constraintName(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) return violation.getConstraintName();
        }
        return null;
    }
}
