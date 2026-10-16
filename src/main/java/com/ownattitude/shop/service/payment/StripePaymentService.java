package com.ownattitude.shop.service.payment;

import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.CartItem;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.enums.CartStatus;
import com.ownattitude.shop.exceptions.CartException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.repository.CartRepository;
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
    private final CartRepository cartRepository;

    @Value("${stripe.success-url}")
    private String successUrl;

    @Value("${stripe.cancel-url}")
    private String cancelUrl;


    @Override
    public String startCheckout(UUID userId, UUID idempotencyKey) {
        log.info("Payment process started");

        Cart cart = getCart(userId);
        validateCart(cart, userId);

        BigDecimal cartPrice = getCartPrice(cart);
        List<LineItem> lineItems = getLineItems(cart);

        var params = SessionCreateParams.builder()
            .setClientReferenceId(cart.getId().toString())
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

            return session.getUrl();

        } catch (StripeException exception) {
            throw new IllegalStateException(
                "Failed to create Stripe checkout session",
                exception
            );
        }
    }

    private Cart getCart(UUID userId) throws ResourceNotFoundException {
        return cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE)
            .orElseThrow(() -> {
                log.debug(
                    "Failed to find active cart for checkout for user={}",
                    userId
                );

                return new ResourceNotFoundException(
                    "Active cart not found",
                    "cart",
                    userId.toString()
                );
            });
    }

    private void validateCart(Cart cart, UUID userId) {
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

    private BigDecimal getCartPrice(Cart cart) throws IllegalStateException {
        BigDecimal total = BigDecimal.ZERO;

        for (CartItem item : cart.getItems()) {
            BigDecimal price = item.getProduct().getPrice();

            if (price.signum() <= 0) {
                throw new IllegalStateException(
                    "Product price must be greater than zero, product="
                        + item.getProduct().getId()
                );
            }

            total = total.add(
                price.multiply(BigDecimal.valueOf(item.getQuantity()))
            );
        }

        if (total.signum() <= 0) {
            throw new IllegalStateException(
                "Cart total must be greater than zero, cart=" + cart.getId()
            );
        }

        return total;
    }

    private List<LineItem> getLineItems(Cart cart) {
        return cart.getItems()
            .stream()
            .map(this::toLineItem)
            .toList();
    }

    private LineItem toLineItem(CartItem cartItem) {
        Product product = cartItem.getProduct();

        String name = product.getName();
        long quantity = cartItem.getQuantity().longValue();
        long unitAmount = product.getPrice().movePointRight(2).longValueExact();

        var productData = ProductData.builder()
            .setName(name)
            .build();

        var priceData = PriceData.builder()
            .setCurrency("eur")
            .setUnitAmount(unitAmount)
            .setProductData(productData)
            .build();

        return LineItem.builder()
            .setQuantity(quantity)
            .setPriceData(priceData)
            .build();
    }

}
