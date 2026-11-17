package com.ownattitude.shop.service.payment;

import com.ownattitude.shop.entity.*;
import com.ownattitude.shop.enums.CartStatus;
import com.ownattitude.shop.enums.CheckoutStage;
import com.ownattitude.shop.exceptions.CartException;
import com.ownattitude.shop.exceptions.CheckoutException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.order.OrderService;
import com.stripe.StripeClient;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;
import com.stripe.param.checkout.SessionCreateParams.LineItem;
import com.stripe.param.checkout.SessionCreateParams.LineItem.PriceData;
import com.stripe.param.checkout.SessionCreateParams.LineItem.PriceData.ProductData;
import com.stripe.param.checkout.SessionCreateParams.Mode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class StripePaymentService implements IPaymentService {
    private final StripeClient stripeClient;
    private final CartService cartService;
    private final OrderService orderService;

    @Value("${stripe.success-url}")
    private String successUrl;

    @Value("${stripe.cancel-url}")
    private String cancelUrl;

    @Value("${stripe.shipping-countries:SK}")
    private List<String> shippingCountries = List.of("SK");


    @Override
    public Session ensureCheckoutSession(Order order) throws CheckoutException {
        Session session;

        try {
            session = getSession(order);
        } catch (StripeException cause) {
            throw new CheckoutException(
                "Failed to create checkout session",
                CheckoutStage.SESSION_CREATION,
                order.getId(),
                cause
            );
        }

        try {
            orderService.attachPaymentSessionId(order.getId(), session.getId());
        } catch (RuntimeException cause) {
            throw new CheckoutException(
                "Failed to attach checkout session to order",
                CheckoutStage.SESSION_ATTACHMENT,
                order.getId(),
                session.getId(),
                cause
            );
        }
        return session;
    }

    @Override
    public String startCheckout(UUID userId, UUID idempotencyKey) {
        log.info("Checkout started, userId={} idempotencyKey={}", userId, idempotencyKey);

        Order order = getOrCreateOrder(userId, idempotencyKey);
        Session session = ensureCheckoutSession(order);
        return session.getUrl();
    }

    private Session getSession(Order order) throws StripeException {
        if (order.getPaymentSessionId() != null) {
            Session existing = stripeClient.v1()
                .checkout()
                .sessions()
                .retrieve(order.getPaymentSessionId());

            if (!existing.getStatus().equals("open")) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Checkout session is no longer open");
            }

            return existing;
        }
        // Stripe may prune idempotency keys after 24 hours. An unattached session
        // may already exist after a timeout: never recreate it beyond that window.
        if (orderIsExpired(order)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Checkout retry window has expired");
        }

        List<LineItem> lineItems = getLineItems(order);

        UUID orderId = order.getId();
        SessionCreateParams params = getSessionCreateParams(orderId, lineItems);
        RequestOptions options = getOptions(orderId);

        Session session = stripeClient.v1()
            .checkout()
            .sessions()
            .create(params, options);

        log.info("Checkout session created, orderId={} paymentSessionId={}", orderId, session.getId());
        return session;
    }

    private static boolean orderIsExpired(Order order) {
        return order.getCreatedAt() != null && order.getCreatedAt().isBefore(Instant.now().minus(Duration.ofHours(23)));
    }

    private SessionCreateParams getSessionCreateParams(UUID orderId, List<LineItem> lineItems) {
        var params = SessionCreateParams.builder()
            .setClientReferenceId(orderId.toString())
            .setMode(Mode.PAYMENT)
            .addAllLineItem(lineItems)
            .setSuccessUrl(successUrl)
            .setCancelUrl(cancelUrl)
            .setShippingAddressCollection(SessionCreateParams.ShippingAddressCollection.builder()
                .addAllAllowedCountry(shippingCountries.stream().map(country ->
                        SessionCreateParams.ShippingAddressCollection.AllowedCountry.valueOf(country.trim()))
                    .toList()).build())
            .setPhoneNumberCollection(SessionCreateParams.PhoneNumberCollection.builder().setEnabled(true).build())
            .build();

        log.debug("Checkout session parameters prepared, orderId={}", orderId);
        return params;
    }

    private static RequestOptions getOptions(UUID orderId) {
        var options = RequestOptions.builder()
            .setIdempotencyKey("checkout: " + orderId)
            .build();

        log.debug("Stripe request options prepared, orderId={}", orderId);
        return options;
    }

    private Order getOrCreateOrder(UUID userId, UUID idempotencyKey) {
        var existing = orderService.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            log.debug("Reusing checkout order, userId={} orderId={} idempotencyKey={}",
                userId, existing.get().getId(), idempotencyKey);
            return existing.get();
        }

        Cart cart;
        try {
            cart = cartService.getCartByUserIdAndStatus(userId, CartStatus.ACTIVE);
        } catch (ResourceNotFoundException cause) {
            return orderService.findByUserIdAndIdempotencyKey(userId, idempotencyKey)
                .orElseThrow(() -> new CheckoutException(
                    "No active cart or existing checkout order found",
                    CheckoutStage.ORDER_CREATION, null, cause
                ));
        }

        validateCart(cart, userId);
        try {
            return orderService.findOrCreateOrder(cart, idempotencyKey);
        } catch (DataIntegrityViolationException cause) {
            if (!isOrderIdempotencyConflict(cause)) {
                throw new CheckoutException(
                    "Failed to create checkout order", CheckoutStage.ORDER_CREATION, null, cause
                );
            }

            return orderService.findByUserIdAndIdempotencyKey(userId, idempotencyKey)
                .orElseThrow(() -> new CheckoutException(
                    "Checkout order not found after idempotency conflict",
                    CheckoutStage.ORDER_CREATION, null, cause
                ));
        }
    }

    private boolean isOrderIdempotencyConflict(DataIntegrityViolationException exception) {
        Throwable cause = exception;

        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation) {
                String constraintName = violation.getConstraintName();
                return "uk_orders_user_id_idempotency_key".equals(constraintName);
            }

            cause = cause.getCause();
        }

        return false;
    }

    private void validateCart(Cart cart, UUID userId) {
        validateQuantityAndStock(cart, userId);
        validatePrices(cart, userId);
    }

    private static void validateQuantityAndStock(Cart cart, UUID userId) {
        if (cart.getItems().isEmpty()) {
            log.info(
                "Checkout rejected because cart is empty, cart={} user={}",
                cart.getId(), userId
            );
            throw new CartException("Cart is empty", userId.toString(), null);
        }

        for (CartItem item : cart.getItems()) {
            int itemQuantity = item.getQuantity();
            int productStock = item.getProduct().getStock();

            if (itemQuantity <= 0) {
                log.error(
                    "Cart item quantity must be positive, cart={} product={} quantity={}",
                    cart.getId(), item.getProduct().getId(), itemQuantity
                );
                throw new CartException("Cart item quantity must be greater than zero",
                    userId.toString(), item.getProduct().getId().toString());
            }

            if (itemQuantity > productStock) {
                log.info(
                    "Checkout rejected due to insufficient stock, cart={} product={} quantity={} stock={}",
                    cart.getId(), item.getProduct().getId(), itemQuantity, productStock
                );
                throw new CartException(
                    "Requested quantity exceeds available stock",
                    userId.toString(), item.getProduct().getId().toString()
                );
            }
        }
    }

    private void validatePrices(Cart cart, UUID userId) throws CartException {
        for (CartItem item : cart.getItems()) {
            Product product = item.getProduct();
            BigDecimal price = product.getPrice();

            if (price.signum() <= 0) {
                throw new CartException(
                    "Product price must be greater than zero",
                    userId.toString(), product.getId().toString()
                );
            }

        }
    }

    private List<LineItem> getLineItems(Order order) {
        String currency = order.getCurrency();

        return order.getItems()
            .stream()
            .sorted(Comparator.comparing(OrderItem::getId))
            .map(item -> toLineItem(item, currency))
            .toList();
    }

    private LineItem toLineItem(OrderItem orderItem, String currency) {
        String name = orderItem.getProductName();
        long quantity = orderItem.getQuantity().longValue();

        long unitAmount = orderItem.getUnitPrice()
            .movePointRight(2)
            .longValueExact();

        var productData = ProductData.builder()
            .setName(name)
            .build();

        var priceData = PriceData.builder()
            .setCurrency(currency)
            .setUnitAmount(unitAmount)
            .setProductData(productData)
            .build();

        return LineItem.builder()
            .setQuantity(quantity)
            .setPriceData(priceData)
            .build();
    }
}
