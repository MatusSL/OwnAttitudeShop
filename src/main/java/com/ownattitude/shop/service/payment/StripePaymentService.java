package com.ownattitude.shop.service.payment;

import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.entity.CartItem;
import com.ownattitude.shop.enums.CartStatus;
import com.ownattitude.shop.exceptions.CartException;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.repository.CartRepository;
import com.stripe.StripeClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class StripePaymentService implements IPaymentService {
    private final StripeClient stripeClient;
    private final CartRepository cartRepository;


    @Override
    public String startCheckout(UUID userId) {
        log.info("Payment process started");

        Cart cart = getCart(userId);
        validateCart(cart, userId);

        BigDecimal cartPrice = getCartPrice(cart);

        return "";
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

}
