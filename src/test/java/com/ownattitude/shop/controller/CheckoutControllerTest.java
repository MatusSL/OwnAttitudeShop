package com.ownattitude.shop.controller;

import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.enums.CheckoutStage;
import com.ownattitude.shop.exceptions.CheckoutException;
import com.ownattitude.shop.filter.JwtAuthentificationFilter;
import com.ownattitude.shop.service.payment.IPaymentService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
    controllers = CheckoutController.class,
    properties = "api.prefix=/api/v1",
    excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = JwtAuthentificationFilter.class)
)
class CheckoutControllerTest {
    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private IPaymentService payments;
    @MockitoBean
    private com.ownattitude.shop.service.order.GuestOrderService guestOrders;
    private final UUID userId = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(strings = {"Idempotency-Key", "idempotency-key"})
    void acceptsUuidHeaderAndUsesAuthenticatedUser(String header) throws Exception {
        when(payments.startCheckout(userId, key)).thenReturn("https://checkout.stripe.test/session");
        mvc.perform(post("/api/v1/checkout").with(authenticatedUser()).with(csrf())
                .header(header, key).param("userId", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").value("https://checkout.stripe.test/session"))
            .andExpect(jsonPath("$.message").value("checkout session created"));
        verify(payments).startCheckout(userId, key);
        verifyNoMoreInteractions(payments);
    }

    @Test
    void missingIdempotencyHeaderReturnsBadRequest() throws Exception {
        mvc.perform(post("/api/v1/checkout").with(authenticatedUser()).with(csrf()))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(payments);
    }

    @Test
    void losingStockRaceReturnsConflict() throws Exception {
        when(payments.startCheckout(userId, key)).thenThrow(
            new com.ownattitude.shop.exceptions.StockUnavailableException("Cannot buy more than stock"));
        mvc.perform(post("/api/v1/checkout").with(authenticatedUser()).with(csrf())
                .header("Idempotency-Key", key))
            .andExpect(status().isConflict());
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "12345", ""})
    void malformedIdempotencyHeaderReturnsBadRequest(String value) throws Exception {
        mvc.perform(post("/api/v1/checkout").with(authenticatedUser()).with(csrf()).header("Idempotency-Key", value))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(payments);
    }

    @Test
    void getCannotStartCheckout() throws Exception {
        mvc.perform(get("/api/v1/checkout").with(authenticatedUser()))
            .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(payments);
    }

    @Test
    void unauthenticatedRequestCannotStartCheckout() throws Exception {
        mvc.perform(post("/api/v1/checkout").with(csrf()).header("Idempotency-Key", key))
            .andExpect(status().is4xxClientError());
        verifyNoInteractions(payments);
    }

    @Test
    void unexpectedFailureReturnsGenericMessageWithoutInternalDetails() throws Exception {
        when(payments.startCheckout(userId, key)).thenThrow(new IllegalStateException("Sensitive internal detail"));
        mvc.perform(post("/api/v1/checkout").with(authenticatedUser()).with(csrf()).header("Idempotency-Key", key))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.message").value("Something went wrong"));
    }

    @Test
    void checkoutFailureReturnsGenericMessageWithoutDiagnosticDetails() throws Exception {
        var failure = new CheckoutException(
            "Sensitive database detail",
            CheckoutStage.ORDER_CREATION, null,
            new IllegalStateException("Internal cause")
        );
        when(payments.startCheckout(userId, key)).thenThrow(failure);

        mvc.perform(post("/api/v1/checkout").with(authenticatedUser()).with(csrf()).header("Idempotency-Key", key))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.data").isEmpty())
            .andExpect(jsonPath("$.message").value("Unable to complete checkout"));
    }

    private RequestPostProcessor authenticatedUser() {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            User.builder().id(userId).build(), null, List.of(new SimpleGrantedAuthority("USER"))));
    }
}
