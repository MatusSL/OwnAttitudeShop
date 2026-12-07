package com.ownattitude.shop.controller;

import com.ownattitude.shop.config.SecurityConfig;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.filter.JwtAuthentificationFilter;
import com.ownattitude.shop.model.RateLimitResult;
import com.ownattitude.shop.request.GuestCheckoutRequest;
import com.ownattitude.shop.security.AuthEntryPoint;
import com.ownattitude.shop.security.JsonAccessDeniedHandler;
import com.ownattitude.shop.service.jwt.JwtService;
import com.ownattitude.shop.service.order.GuestOrderService;
import com.ownattitude.shop.service.payment.IPaymentService;
import com.ownattitude.shop.service.ratelimit.IRateLimitService;
import com.stripe.model.checkout.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = CheckoutController.class, properties = "api.prefix=/api/v1")
@Import({
    SecurityConfig.class, JwtAuthentificationFilter.class, ApiExceptionHandler.class,
    AuthEntryPoint.class, JsonAccessDeniedHandler.class
})
class GuestCheckoutControllerTest {
    @Autowired
    MockMvc mvc;
    @MockitoBean
    IPaymentService payments;
    @MockitoBean
    GuestOrderService orders;
    @MockitoBean
    JwtService jwt;
    @MockitoBean
    UserDetailsService users;
    @MockitoBean
    AuthenticationProvider authProvider;
    @MockitoBean
    IRateLimitService rateLimits;
    UUID key = UUID.randomUUID();
    UUID productId = UUID.randomUUID();

    @BeforeEach
    void allowRequests() {
        when(rateLimits.tryConsume(any(), any())).thenReturn(new RateLimitResult(true, 0));
    }

    @Test
    void startsGuestCheckoutWithoutAuthenticationAndPassesQuantityAndKey() throws Exception {
        Order order = Order.builder().id(UUID.randomUUID()).build();
        when(orders.findOrCreate(any(), eq(key))).thenReturn(order);
        Session session = new Session();
        session.setUrl("https://checkout.stripe.test/guest");
        when(payments.ensureCheckoutSession(order)).thenReturn(session);
        mvc.perform(post("/api/v1/checkout/guest").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(session.getUrl()));
        verify(orders).findOrCreate(new GuestCheckoutRequest(java.util.List.of(
            new GuestCheckoutRequest.Item(productId, 2))), key);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"items\":[]}", "{\"items\":[null]}",
        "{\"items\":[{\"productId\":\"invalid\",\"quantity\":1}]}",
        "{\"items\":[{\"quantity\":1}]}", "{\"items\":[{\"productId\":null,\"quantity\":1}]}", "null", "[1]"})
    void invalidBodiesReturnBadRequest(String body) throws Exception {
        mvc.perform(post("/api/v1/checkout/guest").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(orders, payments);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "0", "-1", "1000", "1.5"})
    void invalidQuantitiesReturnBadRequest(String quantity) throws Exception {
        mvc.perform(post("/api/v1/checkout/guest").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":" + quantity + "}]}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(orders, payments);
    }

    @Test
    void missingAndInvalidKeysAreRejected() throws Exception {
        mvc.perform(post("/api/v1/checkout/guest").contentType(MediaType.APPLICATION_JSON).content(body()))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/checkout/guest").header("Idempotency-Key", "bad-key")
                .contentType(MediaType.APPLICATION_JSON).content(body()))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(orders, payments);
    }

    @Test
    void authenticatedCheckoutAndOrderHistoryRemainProtected() throws Exception {
        mvc.perform(post("/api/v1/checkout").header("Idempotency-Key", key)).andExpect(status().is4xxClientError());
        mvc.perform(get("/api/v1/orders")).andExpect(status().is4xxClientError());
        mvc.perform(get("/api/v1/cart")).andExpect(status().is4xxClientError());
        verifyNoInteractions(orders, payments);
    }

    @Test
    void rateLimitedRequestsDoNotReserveStockOrCallStripe() throws Exception {
        when(rateLimits.tryConsume(any(), any())).thenReturn(new RateLimitResult(false, 10));
        mvc.perform(post("/api/v1/checkout/guest").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body()))
            .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "10"));
        verifyNoInteractions(orders, payments);
    }

    private String body() {
        return "{\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":2}]}";
    }
}
