package com.ownattitude.shop.controller;

import com.ownattitude.shop.config.JwtAuthentificationFilter;
import com.ownattitude.shop.dto.CartItemDto;
import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.enums.Role;
import com.ownattitude.shop.service.cart.ICartService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = CartController.class,
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = JwtAuthentificationFilter.class
        )
)
class CartControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ICartService cartService;
    

    @Test
    void addToCartReturnsOkAndCallsService() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        User authenticatedUser = new User();
        authenticatedUser.setId(userId);
        authenticatedUser.setDisplayName("Test User");
        authenticatedUser.setEmail("test@example.com");
        authenticatedUser.setPasswordHash("password");
        authenticatedUser.setRole(Role.USER);

        CartItemDto addedItem = new CartItemDto();
        addedItem.setProductName("Test Hoodie");

        when(cartService.addToCart(userId, productId, 2))
                .thenReturn(addedItem);

        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                authenticatedUser,
                null,
                List.of(new SimpleGrantedAuthority("USER"))
        );

        mockMvc.perform(post("/api/v1/cart/items")
                        .with(authentication(authentication))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "productId": "%s",
                                  "quantity": 2
                                }
                                """.formatted(productId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("200 OK"))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.message")
                        .value("Product Test Hoodie added to cart"));

        verify(cartService).addToCart(userId, productId, 2);
    }
}
