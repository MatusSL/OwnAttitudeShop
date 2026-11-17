package com.ownattitude.shop.service.order;

import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.repository.OrderRepository;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.request.GuestCheckoutRequest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GuestOrderServiceTest {
    @Mock private OrderRepository orders;
    @Mock private ProductRepository products;
    @Mock private JdbcTemplate jdbc;
    @Mock private EntityManager entityManager;
    private GuestOrderService service;

    @BeforeEach
    void setUp() {
        service = new GuestOrderService(orders, products, jdbc, entityManager);
    }

    @ParameterizedTest
    @CsvSource({"0.49, 1, 1", "1000000.00, 1, 1", "500000.00, 2, 1", "500000.00, 1, 2"})
    void rejectsUnsupportedTotalWithoutReservingStock(String price, int quantity, int productCount) {
        List<Product> items = productCount == 1
            ? List.of(product(price)) : List.of(product(price), product(price));
        GuestCheckoutRequest request = request(items, quantity);
        when(products.findAllByIdInForUpdate(any())).thenReturn(items);

        assertThatThrownBy(() -> service.findOrCreate(request, UUID.randomUUID()))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(items).allSatisfy(product -> assertThat(product.getStock()).isEqualTo(10));
        verify(orders, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @CsvSource({"0.50, 1, 0.50", "999999.99, 1, 999999.99", "0.25, 2, 0.50"})
    void acceptsSupportedTotalAndReservesStock(String price, int quantity, String total) {
        Product product = product(price);
        when(products.findAllByIdInForUpdate(any())).thenReturn(List.of(product));
        when(orders.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Order order = service.findOrCreate(request(List.of(product), quantity), UUID.randomUUID());

        assertThat(order.getTotal()).isEqualByComparingTo(total);
        assertThat(product.getStock()).isEqualTo(10 - quantity);
        verify(orders).saveAndFlush(order);
    }

    private static Product product(String price) {
        return Product.builder().id(UUID.randomUUID()).name("Shirt")
            .price(new BigDecimal(price)).stock(10).build();
    }

    private static GuestCheckoutRequest request(List<Product> products, int quantity) {
        return new GuestCheckoutRequest(products.stream()
            .map(product -> new GuestCheckoutRequest.Item(product.getId(), quantity)).toList());
    }
}
