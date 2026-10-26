package com.ownattitude.shop.controller;

import com.ownattitude.shop.config.SecurityConfig;
import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.filter.JwtAuthentificationFilter;
import com.ownattitude.shop.service.jwt.JwtService;
import com.ownattitude.shop.service.ratelimit.IRateLimitService;
import com.ownattitude.shop.service.webhook.StripeWebhookService;
import com.ownattitude.shop.support.SignedStripeEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Acceptance tests for the proposed webhook controller. These currently expose unfinished wiring.
 * Uses the production SecurityConfig and JWT filter, with a mocked webhook service.
 * Discovers webhook controllers by convention; does not invent a passing controller inside the test.
 */
@WebMvcTest(
    useDefaultFilters = false,
    includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*Webhook.*Controller"),
    properties = "api.prefix=/api/v1"
)
@Import({SecurityConfig.class, JwtAuthentificationFilter.class, ApiExceptionHandler.class})
class StripeWebhookEndpointContractTest {
    @Autowired private MockMvc mvc;
    @MockitoBean private StripeWebhookService webhook;
    @MockitoBean private JwtService jwt;
    @MockitoBean private UserDetailsService users;
    @MockitoBean private AuthenticationProvider authProvider;
    @MockitoBean private IRateLimitService rateLimits;

    @Test
    void stripeCanReachWebhookWithoutCustomerJwt() throws Exception {
        String payload = payload();
        String signature = SignedStripeEvent.signature(payload);
        mvc.perform(post("/api/v1/webhooks/stripe").contentType(MediaType.APPLICATION_JSON)
                .content(payload).header("Stripe-Signature", signature))
            .andExpect(status().isOk());
        verify(webhook).handleWebhook(payload, signature);
    }

    @Test
    void webhookPostRouteExistsAndPreservesRawBodyAndSignature() throws Exception {
        String payload = payload();
        String signature = SignedStripeEvent.signature(payload);
        var principal = UsernamePasswordAuthenticationToken.authenticated(
            User.builder().id(UUID.randomUUID()).build(), null, List.of(new SimpleGrantedAuthority("USER")));
        mvc.perform(post("/api/v1/webhooks/stripe").with(authentication(principal))
                .contentType(MediaType.APPLICATION_JSON).content(payload).header("Stripe-Signature", signature))
            .andExpect(status().isOk());
        verify(webhook).handleWebhook(payload, signature);
    }

    @Test
    void checkoutStillRequiresCustomerAuthentication() throws Exception {
        mvc.perform(post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID()))
            .andExpect(status().is4xxClientError());
    }

    private String payload() {
        return SignedStripeEvent.checkout("evt_test_route", "checkout.session.completed",
            UUID.randomUUID().toString(), 2490, "paid").toString();
    }
}
