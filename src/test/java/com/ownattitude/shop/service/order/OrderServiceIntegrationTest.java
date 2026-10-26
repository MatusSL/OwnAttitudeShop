package com.ownattitude.shop.service.order;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.entity.*;
import com.ownattitude.shop.enums.*;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.repository.OrderRepository;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.repository.UserRepository;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.payment.StripePaymentService;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Real PostgreSQL, real Flyway migrations, real Spring transaction proxies. Never calls Stripe.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"})
@Import({OrderService.class, StripeEventService.class})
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
    private OrderRepository orders;
    @Autowired
    private UserRepository users;
    @Autowired
    private ProductRepository products;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private DataSource dataSource;

    @SuppressWarnings("SqlWithoutWhere")
    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM processed_stripe_events");
        jdbc.update("DELETE FROM order_items");
        jdbc.update("DELETE FROM orders");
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
        // Response/error policy is covered separately; this assertion checks durable database state.
        try {
            service.applyPaidCheckout(data);
        } catch (RuntimeException expectedRejection) {
            // A rejection must roll back, rather than commit the claim as successfully processed.
        }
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
        try {
            service.applyPaidCheckout(data);
        } catch (RuntimeException expectedRejection) {
            // The first delivery cannot yet match a persisted session; it must remain retryable.
        }
        service.attachPaymentSessionId(order.getId(), "cs_test_webhook");
        service.applyPaidCheckout(data);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void missingOrderRollsBackStripeEventClaim() {
        var data = StripeWebhookData.builder().eventId("evt_test_missing_order")
            .clientReferenceId(UUID.randomUUID().toString()).build();
        assertThatThrownBy(() -> service.applyPaidCheckout(data))
            .isInstanceOf(ResourceNotFoundException.class);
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
    void differentKeysForSameUserCreateIndependentOrders() {
        Cart cart = cart(user(), "10.00", 1);
        var first = service.findOrCreateOrder(cart, UUID.randomUUID());
        var second = service.findOrCreateOrder(cart, UUID.randomUUID());
        assertThat(first.getId()).isNotEqualTo(second.getId());
        assertThat(orders.count()).isEqualTo(2);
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
        Order second = service.findOrCreateOrder(cart, UUID.randomUUID());
        service.attachPaymentSessionId(first.getId(), "cs_test_unique");
        assertThatThrownBy(() -> service.attachPaymentSessionId(second.getId(), "cs_test_unique"))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(orders.findById(first.getId()).orElseThrow().getPaymentSessionId()).isEqualTo("cs_test_unique");
        assertThat(orders.findById(second.getId()).orElseThrow().getPaymentSessionId()).isNull();
    }

    @Test
    void itemValidationFailureRollsBackOrderAndAllItems() {
        Cart cart = cart(user(), "10.00", 1);
        cart.addItem(CartItem.builder().product(cart.getItems().getFirst().getProduct()).quantity(0).build());
        assertThatThrownBy(() -> service.findOrCreateOrder(cart, UUID.randomUUID())).isInstanceOf(RuntimeException.class);
        assertThat(orders.count()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_items", Long.class)).isZero();
    }

    @Test
    void userHistoryFiltersStatusAndOwnerWhileAdminIncludesAllStatuses() {
        User first = user();
        User second = user();
        Cart firstCart = cart(first, "10.00", 1);
        Cart secondCart = cart(second, "20.00", 1);
        Order paid = service.findOrCreateOrder(firstCart, UUID.randomUUID());
        Order pending = service.findOrCreateOrder(firstCart, UUID.randomUUID());
        Order cancelled = service.findOrCreateOrder(firstCart, UUID.randomUUID());
        Order otherUsersPaid = service.findOrCreateOrder(secondCart, UUID.randomUUID());
        status(paid, OrderStatus.PAID);
        status(cancelled, OrderStatus.CANCELLED);
        status(otherUsersPaid, OrderStatus.PAID);
        var history = service.getAllByUserId(first.getId(), PageRequest.of(0, 20));
        assertThat(history.getContent()).extracting(OrderDto::getId).containsExactly(paid.getId());
        assertThat(history.getTotalElements()).isEqualTo(1);
        assertThat(service.getAllOrders(PageRequest.of(0, 20)).getContent()).extracting(OrderDto::getId)
            .containsExactlyInAnyOrder(paid.getId(), pending.getId(), cancelled.getId(), otherUsersPaid.getId());
    }

    @Test
    void paginationCountsOrdersRatherThanJoinedItemRowsAndBreaksTimestampTies() {
        Cart cart = cart(user(), "10.00", 1);
        cart.addItem(CartItem.builder().product(cart.getItems().getFirst().getProduct()).quantity(2).build());
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Order saved = service.findOrCreateOrder(cart, UUID.randomUUID());
            status(saved, OrderStatus.PAID);
            ids.add(saved.getId());
        }
        //noinspection SqlWithoutWhere
        jdbc.update("UPDATE orders SET created_at = TIMESTAMPTZ '2026-01-01 00:00:00+00'");
        // PostgreSQL UUID order is unsigned byte order, unlike UUID.compareTo for negative high bits.
        ids.sort(Comparator.comparing(UUID::toString).reversed());
        var first = service.getAllByUserId(cart.getUser().getId(), PageRequest.of(0, 2));
        var second = service.getAllByUserId(cart.getUser().getId(), PageRequest.of(1, 2));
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
        when(cartService.getByUserIdAndStatus(cart.getUser().getId(), CartStatus.ACTIVE)).thenAnswer(call -> {
            await(barrier);
            return cart;
        });
        var stripe = mock(StripeClient.class, RETURNS_DEEP_STUBS);
        var requestedOrderIds = new ConcurrentLinkedQueue<String>();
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
        assertThat(requestedOrderIds).hasSize(2).containsOnly(orders.findAll().getFirst().getId().toString());
        assertThat(orders.findAll().getFirst().getPaymentSessionId()).isEqualTo("cs_test_concurrent");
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
        return cart;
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
