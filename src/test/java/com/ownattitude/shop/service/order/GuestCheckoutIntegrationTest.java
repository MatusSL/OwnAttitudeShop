package com.ownattitude.shop.service.order;

import com.ownattitude.shop.entity.*;
import com.ownattitude.shop.enums.*;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.repository.*;
import com.ownattitude.shop.request.GuestCheckoutRequest;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.product.ProductService;
import com.ownattitude.shop.service.stripeevent.StripeEventService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.*;

@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"})
@Import({GuestOrderService.class, OrderService.class, CartService.class, ProductService.class, StripeEventService.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class GuestCheckoutIntegrationTest {
    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @Autowired GuestOrderService guests;
    @Autowired OrderService orderService;
    @Autowired ProductRepository products;
    @Autowired OrderRepository orders;
    @Autowired UserRepository users;
    @Autowired CartRepository carts;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;

    @AfterEach
    void clean() {
        for (String table : List.of("processed_stripe_events", "order_items", "orders", "cart_items", "carts", "products", "users")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    @Test
    void snapshotsBackendPricesAndMergesDuplicateIds() {
        Product product = product(10);
        Order order = guests.findOrCreate(request(product, 2, 3), UUID.randomUUID());
        assertThat(order.getUser()).isNull();
        assertThat(order.getCart()).isNull();
        assertThat(order.getItems()).singleElement().satisfies(item -> {
            assertThat(item.getQuantity()).isEqualTo(5);
            assertThat(item.getProductName()).isEqualTo(product.getName());
            assertThat(item.getUnitPrice()).isEqualByComparingTo("12.50");
        });
        assertThat(order.getTotal()).isEqualByComparingTo("62.50");
        assertThat(stock(product)).isEqualTo(5);
    }

    @Test
    void concurrentRetriesOfLastItemCreateOneOrderAndDeductOnce() throws Exception {
        Product product = product(1);
        UUID key = UUID.randomUUID();
        var results = race(8, i -> guests.findOrCreate(request(product, 1), key));
        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOf(Order.class));
        assertThat(results.stream().map(result -> ((Order) result).getId()).distinct()).hasSize(1);
        assertThat(orders.count()).isEqualTo(1);
        assertThat(stock(product)).isZero();
    }

    @Test
    void differentGuestBuyersCompeteForLastItem() throws Exception {
        Product product = product(1);
        var results = race(8, i -> guests.findOrCreate(request(product, 1), UUID.randomUUID()));
        assertThat(results.stream().filter(Order.class::isInstance)).hasSize(1);
        assertThat(results.stream().filter(ResponseStatusException.class::isInstance)).hasSize(7);
        assertThat(orders.count()).isEqualTo(1);
        assertThat(stock(product)).isZero();
    }

    @Test
    void authenticatedBuyerAndGuestCompeteForLastItem() throws Exception {
        Product product = product(1);
        Cart cart = cart(product);
        var results = race(2, i -> i == 0 ? guests.findOrCreate(request(product, 1), UUID.randomUUID())
            : orderService.findOrCreateOrder(cart, UUID.randomUUID()));
        assertThat(results.stream().filter(Order.class::isInstance)).hasSize(1);
        assertThat(results.stream().filter(Throwable.class::isInstance)).hasSize(1);
        assertThat(orders.count()).isEqualTo(1);
        assertThat(stock(product)).isZero();
        if (((Order) results.stream().filter(Order.class::isInstance).findFirst().orElseThrow()).getUser() == null) {
            assertThat(carts.findById(cart.getId()).orElseThrow().getStatus()).isEqualTo(CartStatus.ACTIVE);
        }
    }

    @Test
    void twoAuthenticatedUsersCompeteForLastItem() throws Exception {
        Product product = product(1);
        List<Cart> buyers = List.of(cart(product), cart(product));
        var results = race(2, i -> orderService.findOrCreateOrder(buyers.get(i), UUID.randomUUID()));
        assertThat(results.stream().filter(Order.class::isInstance)).hasSize(1);
        assertThat(results.stream().filter(com.ownattitude.shop.exceptions.StockUnavailableException.class::isInstance))
            .hasSize(1);
        assertThat(orders.count()).isEqualTo(1);
        assertThat(stock(product)).isZero();
    }

    @Test
    void conflictingPayloadsWithSameKeyHaveOneWinner() throws Exception {
        Product product = product(10);
        UUID key = UUID.randomUUID();
        var results = race(2, i -> guests.findOrCreate(request(product, i + 1), key));
        assertThat(results.stream().filter(Order.class::isInstance)).hasSize(1);
        assertThat(results.stream().filter(ResponseStatusException.class::isInstance)).hasSize(1);
        Order winner = (Order) results.stream().filter(Order.class::isInstance).findFirst().orElseThrow();
        assertThat(stock(product)).isEqualTo(10 - winner.getItems().getFirst().getQuantity());
        assertThat(orders.count()).isEqualTo(1);
    }

    @Test
    void reversedProductOrderDoesNotDeadlock() throws Exception {
        Product a = product(2), b = product(2);
        var results = race(2, i -> guests.findOrCreate(new GuestCheckoutRequest(i == 0
            ? List.of(item(a, 1), item(b, 1)) : List.of(item(b, 1), item(a, 1))), UUID.randomUUID()));
        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOf(Order.class));
        assertThat(stock(a)).isZero();
        assertThat(stock(b)).isZero();
    }

    @Test
    void insufficientItemRollsBackEntireReservationAndAllowsRetry() {
        Product a = product(3), b = product(0);
        UUID key = UUID.randomUUID();
        var request = new GuestCheckoutRequest(List.of(item(a, 2), item(b, 1)));
        assertThatThrownBy(() -> guests.findOrCreate(request, key)).isInstanceOf(ResponseStatusException.class);
        assertThat(orders.count()).isZero();
        assertThat(stock(a)).isEqualTo(3);
        jdbc.update("UPDATE products SET stock=1 WHERE id=?", b.getId());
        assertThat(guests.findOrCreate(request, key).getItems()).hasSize(2);
        assertThat(stock(a)).isEqualTo(1);
    }

    @Test
    void missingProductDoesNotReserveOtherItems() {
        Product a = product(3);
        var request = new GuestCheckoutRequest(List.of(item(a, 1), new GuestCheckoutRequest.Item(UUID.randomUUID(), 1)));
        assertThatThrownBy(() -> guests.findOrCreate(request, UUID.randomUUID())).isInstanceOf(ResponseStatusException.class);
        assertThat(stock(a)).isEqualTo(3);
        assertThat(orders.count()).isZero();
    }

    @Test
    void cachedProductCannotOverwriteACommittedStockChange() {
        Product product = product(1);
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            assertThat(products.findById(product.getId()).orElseThrow().getStock()).isEqualTo(1);
            try (var executor = Executors.newSingleThreadExecutor()) {
                try {
                    executor.submit(() -> jdbc.update("UPDATE products SET stock=0 WHERE id=?", product.getId()))
                        .get(10, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                }
            }
            assertThatThrownBy(() -> guests.findOrCreate(request(product, 1), UUID.randomUUID()))
                .isInstanceOf(ResponseStatusException.class);
            tx.setRollbackOnly();
        });
        assertThat(stock(product)).isZero();
        assertThat(orders.count()).isZero();
    }

    @Test
    void oversizedTotalRollsBackAllStockChanges() {
        Product product = product(999);
        jdbc.update("UPDATE products SET price=9999999999.99 WHERE id=?", product.getId());
        assertThatThrownBy(() -> guests.findOrCreate(request(product, 999), UUID.randomUUID()))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(stock(product)).isEqualTo(999);
        assertThat(orders.count()).isZero();
    }

    @ParameterizedTest @ValueSource(ints = {-1, 0, 1000, Integer.MAX_VALUE})
    void rejectsInvalidQuantity(int quantity) {
        Product product = product(3);
        assertThatThrownBy(() -> guests.findOrCreate(request(product, quantity), UUID.randomUUID()))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(stock(product)).isEqualTo(3);
        assertThat(orders.count()).isZero();
    }

    @Test
    void rejectsDuplicateQuantityOverLimit() {
        Product product = product(2000);
        assertThatThrownBy(() -> guests.findOrCreate(request(product, 999, 999), UUID.randomUUID()))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(stock(product)).isEqualTo(2000);
    }

    @Test
    void retryAfterProductPriceChangeKeepsOriginalSnapshotEvenWithZeroStock() {
        Product product = product(1);
        UUID key = UUID.randomUUID();
        Order order = guests.findOrCreate(request(product, 1), key);
        jdbc.update("UPDATE products SET price=99.00, name='Changed' WHERE id=?", product.getId());
        Order retry = guests.findOrCreate(request(product, 1), key);
        assertThat(retry.getId()).isEqualTo(order.getId());
        assertThat(retry.getTotal()).isEqualByComparingTo("12.50");
        assertThat(retry.getItems().getFirst().getProductName()).isEqualTo(product.getName());
    }

    @Test
    void guestKeyDoesNotCollideWithAuthenticatedKey() {
        Product product = product(2);
        UUID key = UUID.randomUUID();
        Order auth = orderService.findOrCreateOrder(cart(product), key);
        Order guest = guests.findOrCreate(request(product, 1), key);
        assertThat(auth.getId()).isNotEqualTo(guest.getId());
        assertThat(stock(product)).isZero();
    }

    @Test
    void paidGuestWebhookStoresBuyerAndDoesNotDeductStockAgain() {
        Product product = product(1);
        Order order = guests.findOrCreate(request(product, 1), UUID.randomUUID());
        orderService.attachPaymentSessionId(order.getId(), "cs_guest");
        orderService.applyCheckout(data(order, "evt_paid"), CheckoutOutcome.PAID);
        Order saved = orders.findById(order.getId()).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(saved.getBuyerEmail()).isEqualTo("guest@example.com");
        assertThat(saved.getBuyerPhone()).isEqualTo("+421900123456");
        assertThat(saved.getShippingRecipientName()).isEqualTo("Recipient");
        assertThat(saved.getShippingCountry()).isEqualTo("SK");
        assertThat(stock(product)).isZero();
        assertThatThrownBy(() -> guests.findOrCreate(request(product, 1), order.getIdempotencyKey()))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void concurrentDifferentExpiryEventsRestoreStockExactlyOnce() throws Exception {
        Product product = product(1);
        Order order = guests.findOrCreate(request(product, 1), UUID.randomUUID());
        orderService.attachPaymentSessionId(order.getId(), "cs_guest");
        var results = race(4, i -> {
            orderService.applyCheckout(data(order, "evt_expiry_" + i), CheckoutOutcome.UNSUCCESSFUL);
            return true;
        });
        assertThat(results).containsOnly(true);
        assertThat(stock(product)).isEqualTo(1);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThatThrownBy(() -> guests.findOrCreate(request(product, 1), order.getIdempotencyKey()))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void concurrentDuplicatePaidEventsAreClaimedOnce() throws Exception {
        Product product = product(1);
        Order order = guests.findOrCreate(request(product, 1), UUID.randomUUID());
        orderService.attachPaymentSessionId(order.getId(), "cs_guest");
        var results = race(4, i -> {
            orderService.applyCheckout(data(order, "evt_same"), CheckoutOutcome.PAID);
            return true;
        });
        assertThat(results).containsOnly(true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_stripe_events", Long.class)).isEqualTo(1);
        assertThat(stock(product)).isZero();
    }

    @Test
    void concurrentGuestCheckoutCallsShareOneStripeSession() throws Exception {
        Product product = product(1);
        UUID key = UUID.randomUUID();
        var stripe = org.mockito.Mockito.mock(com.stripe.StripeClient.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
        var sessions = new ConcurrentHashMap<String, com.stripe.model.checkout.Session>();
        var requests = new ConcurrentLinkedQueue<Map<String, Object>>();
        org.mockito.Mockito.when(stripe.v1().checkout().sessions().create(
            org.mockito.ArgumentMatchers.any(com.stripe.param.checkout.SessionCreateParams.class),
            org.mockito.ArgumentMatchers.any(com.stripe.net.RequestOptions.class))).thenAnswer(call -> {
                com.stripe.param.checkout.SessionCreateParams params = call.getArgument(0);
                com.stripe.net.RequestOptions options = call.getArgument(1);
                requests.add(params.toMap());
                return sessions.computeIfAbsent(options.getIdempotencyKey(), ignored -> {
                    var session = new com.stripe.model.checkout.Session();
                    session.setId("cs_race");
                    session.setStatus("open");
                    session.setUrl("https://checkout.stripe.test/race");
                    return session;
                });
            });
        org.mockito.Mockito.when(stripe.v1().checkout().sessions().retrieve("cs_race"))
            .thenAnswer(call -> sessions.values().iterator().next());
        var payment = new com.ownattitude.shop.service.payment.StripePaymentService(stripe,
            org.mockito.Mockito.mock(CartService.class), orderService);
        org.springframework.test.util.ReflectionTestUtils.setField(payment, "successUrl", "https://shop.test/success");
        org.springframework.test.util.ReflectionTestUtils.setField(payment, "cancelUrl", "https://shop.test/cancel");
        var results = race(8, i -> payment.ensureCheckoutSession(guests.findOrCreate(request(product, 1), key)).getUrl());
        assertThat(results).containsOnly("https://checkout.stripe.test/race");
        assertThat(sessions).hasSize(1);
        assertThat(requests.stream().distinct()).hasSize(1);
        assertThat(orders.count()).isEqualTo(1);
        assertThat(orders.findAll().getFirst().getPaymentSessionId()).isEqualTo("cs_race");
        assertThat(stock(product)).isZero();
    }

    @Test
    void stripeTimeoutThenRetryKeepsOneReservationAndSameStripeKey() throws Exception {
        Product product = product(1);
        UUID key = UUID.randomUUID();
        var stripe = org.mockito.Mockito.mock(com.stripe.StripeClient.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
        var session = new com.stripe.model.checkout.Session();
        session.setId("cs_after_timeout");
        session.setUrl("https://checkout.stripe.test/retry");
        org.mockito.Mockito.when(stripe.v1().checkout().sessions().create(
            org.mockito.ArgumentMatchers.any(com.stripe.param.checkout.SessionCreateParams.class),
            org.mockito.ArgumentMatchers.any(com.stripe.net.RequestOptions.class)))
            .thenThrow(new com.stripe.exception.ApiConnectionException("Simulated network timeout"))
            .thenReturn(session);
        var payment = new com.ownattitude.shop.service.payment.StripePaymentService(stripe,
            org.mockito.Mockito.mock(CartService.class), orderService);
        org.springframework.test.util.ReflectionTestUtils.setField(payment, "successUrl", "https://shop.test/success");
        org.springframework.test.util.ReflectionTestUtils.setField(payment, "cancelUrl", "https://shop.test/cancel");
        assertThatThrownBy(() -> payment.ensureCheckoutSession(guests.findOrCreate(request(product, 1), key)))
            .isInstanceOf(com.ownattitude.shop.exceptions.CheckoutException.class);
        assertThat(stock(product)).isZero();
        assertThat(payment.ensureCheckoutSession(guests.findOrCreate(request(product, 1), key)).getUrl())
            .isEqualTo(session.getUrl());
        var keys = org.mockito.ArgumentCaptor.forClass(com.stripe.net.RequestOptions.class);
        org.mockito.Mockito.verify(stripe.v1().checkout().sessions(), org.mockito.Mockito.times(2)).create(
            org.mockito.ArgumentMatchers.any(com.stripe.param.checkout.SessionCreateParams.class), keys.capture());
        assertThat(keys.getAllValues()).extracting(com.stripe.net.RequestOptions::getIdempotencyKey)
            .containsOnly("checkout: " + orders.findAll().getFirst().getId());
        assertThat(orders.count()).isEqualTo(1);
        assertThat(stock(product)).isZero();
    }

    private StripeWebhookData data(Order order, String eventId) {
        return StripeWebhookData.builder().eventId(eventId).sessionId("cs_guest")
            .clientReferenceId(order.getId().toString()).amount(order.getTotal()).currency("eur")
            .buyerName("Buyer").buyerEmail("guest@example.com").buyerPhone("+421900123456")
            .shippingRecipientName("Recipient").shippingAddressLine1("Street 1").shippingCity("Bratislava")
            .shippingPostalCode("81101").shippingCountry("SK").build();
    }

    private Product product(int stock) {
        return products.saveAndFlush(Product.builder().name("Shirt").price(new BigDecimal("12.50"))
            .stock(stock).weight(new BigDecimal("0.30")).size(ProductSize.MEDIUM)
            .category(ProductCategory.TSHIRT).description("Test").build());
    }

    private Cart cart(Product product) {
        User user = users.saveAndFlush(User.builder().email(UUID.randomUUID() + "@example.com")
            .displayName("Buyer").passwordHash("test").role(Role.USER).build());
        Cart cart = Cart.builder().user(user).build();
        cart.addItem(CartItem.builder().product(product).quantity(1).build());
        return carts.saveAndFlush(cart);
    }

    private int stock(Product product) { return products.findById(product.getId()).orElseThrow().getStock(); }
    private GuestCheckoutRequest.Item item(Product product, int quantity) {
        return new GuestCheckoutRequest.Item(product.getId(), quantity);
    }
    private GuestCheckoutRequest request(Product product, int... quantities) {
        return new GuestCheckoutRequest(Arrays.stream(quantities).mapToObj(q -> item(product, q)).toList());
    }

    // All workers reach the barrier before any checkout begins. Every future has a timeout.
    private List<Object> race(int workers, IntFunction<Object> action) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(workers);
        try (var executor = Executors.newFixedThreadPool(workers)) {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                int index = i;
                futures.add(executor.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    try { return action.apply(index); }
                    catch (RuntimeException failure) { return failure; }
                }));
            }
            List<Object> results = new ArrayList<>();
            try {
                for (var future : futures) results.add(future.get(20, TimeUnit.SECONDS));
                return results;
            } finally {
                executor.shutdownNow();
            }
        }
    }
}
