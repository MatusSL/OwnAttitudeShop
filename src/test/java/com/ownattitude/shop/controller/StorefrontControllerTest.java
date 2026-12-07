package com.ownattitude.shop.controller;

import com.ownattitude.shop.config.SecurityConfig;
import com.ownattitude.shop.security.AuthEntryPoint;
import com.ownattitude.shop.security.JsonAccessDeniedHandler;
import com.ownattitude.shop.service.jwt.JwtService;
import com.ownattitude.shop.service.ratelimit.IRateLimitService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = StorefrontController.class, properties = "api.prefix=/api/v1")
@Import({SecurityConfig.class, AuthEntryPoint.class, JsonAccessDeniedHandler.class})
class StorefrontControllerTest {
    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private JwtService jwtService;
    @MockitoBean
    private UserDetailsService userDetailsService;
    @MockitoBean
    private AuthenticationProvider authenticationProvider;
    @MockitoBean
    private IRateLimitService rateLimitService;

    @ParameterizedTest
    @ValueSource(strings = {"/index.html", "/styles.css", "/app.js"})
    void guestsCanLoadStorefrontAssets(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/checkout/success", "/checkout/cancel"})
    void checkoutReturnsServeTheStorefront(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk())
            .andExpect(forwardedUrl("/index.html"));
    }

    @Test
    void accountAndAdminEndpointsRemainProtected() throws Exception {
        mvc.perform(get("/api/v1/cart")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/products").contentType("application/json").content("{}"))
            .andExpect(status().isUnauthorized());
    }
}
