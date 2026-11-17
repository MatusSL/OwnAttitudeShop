package com.ownattitude.shop.service.order;

import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.entity.OrderItem;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.enums.OrderStatus;
import com.ownattitude.shop.repository.OrderRepository;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.request.GuestCheckoutRequest;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class GuestOrderService {
    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;
    private static final int MAX_CHECKOUT_ITEMS = 100;
    private static final int MAX_CHECKOUT_QUANTITY = 999;
    private static final BigDecimal MAX_CHECKOUT_TOTAL = new BigDecimal("9999999999.99");

    @Transactional
    public Order findOrCreate(GuestCheckoutRequest request, UUID key) throws ResponseStatusException {
        Map<UUID, Integer> quantities = normalize(request);
        if (key == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency key is required");
        }

        lockIdempotencyKey(key);

        var existing = orderRepository.findByUserIsNullAndIdempotencyKey(key);
        if (existing.isPresent()) {
            return verifyExistingOrder(existing.get(), quantities);
        }

        var lockedProducts = lockProducts(quantities);
        var order = Order.builder()
            .idempotencyKey(key)
            .currency("eur")
            .total(BigDecimal.ZERO)
            .build();

        for (var product : lockedProducts) {
            Integer requestedQuantity = quantities.get(product.getId());
            addItemAndReserveStock(order, product, requestedQuantity);
        }

        return orderRepository.saveAndFlush(order);
    }

    private void lockIdempotencyKey(UUID key) {
        // Transaction-scoped PostgreSQL lock works across application instances.
        // Hash collisions only serialize unrelated requests; uniqueness is enforced separately.
        long lockId = key.getMostSignificantBits() ^ key.getLeastSignificantBits();
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> {
        }, lockId);
    }

    private List<Product> lockProducts(Map<UUID, Integer> quantities) {
        var lockedProducts = productRepository.findAllByIdInForUpdate(quantities.keySet());
        if (lockedProducts.size() != quantities.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "One or more products do not exist");
        }

        lockedProducts.forEach(entityManager::refresh);
        return lockedProducts;
    }

    private static void addItemAndReserveStock(Order order, Product product, int requestedQuantity) {
        if (product.getStock() < requestedQuantity) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Requested quantity exceeds available stock");
        }

        if (product.getPrice().signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Product is not available for checkout");
        }

        var orderItem = OrderItem.builder()
            .product(product)
            .productName(product.getName())
            .unitPrice(product.getPrice())
            .quantity(requestedQuantity)
            .build();

        order.addItem(orderItem);
        order.setTotal(addItemPriceToOrder(product, order, requestedQuantity));

        if (order.getTotal().compareTo(MAX_CHECKOUT_TOTAL) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Checkout total exceeds the supported amount");
        }

        product.setStock(product.getStock() - requestedQuantity);
    }

    private static @NonNull BigDecimal addItemPriceToOrder(Product product, Order order, int requestedQuantity) {
        return order.getTotal().add(product.getPrice().multiply(BigDecimal.valueOf(requestedQuantity)));
    }

    private static @NonNull Order verifyExistingOrder(Order order, Map<UUID, Integer> quantities) throws ResponseStatusException {
        Map<UUID, Integer> savedQuantities = order.getItems()
            .stream()
            .collect(Collectors.toMap(
                item -> item.getProduct().getId(), OrderItem::getQuantity
            ));

        if (!savedQuantities.equals(quantities)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key was used with different items");
        }
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Checkout is already completed or cancelled");
        }

        return order;
    }

    private Map<UUID, Integer> normalize(GuestCheckoutRequest request) {
        if (isInvalidCheckoutRequest(request)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Checkout requires between 1 and 100 items");
        }

        Map<UUID, Integer> result = new TreeMap<>();
        for (var item : request.items()) {
            if (isInvalidItem(item)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid product or quantity");
            }

            int total = result.getOrDefault(item.productId(), 0) + item.quantity();
            if (total > MAX_CHECKOUT_QUANTITY) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product quantity exceeds 999");
            }

            result.put(item.productId(), total);
        }
        return result;
    }

    private static boolean isInvalidCheckoutRequest(GuestCheckoutRequest request) {
        if (request == null) {
            return true;
        }

        var items = request.items();
        return items == null || items.isEmpty() || items.size() > MAX_CHECKOUT_ITEMS;
    }

    private static boolean isInvalidItem(GuestCheckoutRequest.Item item) {
        if (item == null || item.productId() == null) {
            return true;
        }

        Integer quantity = item.quantity();
        return quantity == null || quantity < 1 || quantity > MAX_CHECKOUT_QUANTITY;
    }
}
