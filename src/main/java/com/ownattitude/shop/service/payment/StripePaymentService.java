package com.ownattitude.shop.service.payment;

import com.ownattitude.shop.entity.*;
import com.ownattitude.shop.enums.CartStatus;
import com.ownattitude.shop.exceptions.CartException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.service.cart.CartService;
import com.ownattitude.shop.service.order.OrderService;
import com.stripe.StripeClient;
import com.stripe.exception.StripeException;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;
import com.stripe.param.checkout.SessionCreateParams.LineItem;
import com.stripe.param.checkout.SessionCreateParams.LineItem.PriceData;
import com.stripe.param.checkout.SessionCreateParams.LineItem.PriceData.ProductData;
import com.stripe.param.checkout.SessionCreateParams.Mode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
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


    @Override
    public String startCheckout(UUID userId, UUID idempotencyKey) {
        log.info("Payment process started");

        Cart cart = cartService.getByUserIdAndStatus(userId, CartStatus.ACTIVE);
        validateCart(cart, userId);

        Order order = orderService.createPendingCartOrder(cart);
        List<LineItem> lineItems = getLineItems(order);

        var params = SessionCreateParams.builder()
            .setClientReferenceId(order.getId().toString())
            .setMode(Mode.PAYMENT)
            .addAllLineItem(lineItems)
            .setSuccessUrl(successUrl)
            .setCancelUrl(cancelUrl)
            .build();

        var options = RequestOptions.builder()
            .setIdempotencyKey(idempotencyKey.toString())
            .build();

        try {
            var session = stripeClient.v1()
                .checkout()
                .sessions()
                .create(params, options);

            orderService.attachPaymentSessionId(order.getId(), session.getId());
            return session.getUrl();

        } catch (StripeException | ResourceNotFoundException exception) {
            throw new IllegalStateException(
                "Failed to create Stripe checkout session",
                exception
            );
        }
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
