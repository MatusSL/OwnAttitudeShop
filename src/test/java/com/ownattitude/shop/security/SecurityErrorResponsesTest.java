package com.ownattitude.shop.security;

import com.ownattitude.shop.config.SecurityConfig;
import com.ownattitude.shop.controller.ProductController;
import com.ownattitude.shop.controller.ProductImageController;
import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.filter.JwtAuthentificationFilter;
import com.ownattitude.shop.response.ProductResponse;
import com.ownattitude.shop.service.image.IProductImageService;
import com.ownattitude.shop.service.jwt.JwtService;
import com.ownattitude.shop.service.product.IProductService;
import com.ownattitude.shop.service.ratelimit.IRateLimitService;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.MalformedJwtException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {ProductController.class, ProductImageController.class}, properties = "api.prefix=/shop-api")
@Import({
    SecurityConfig.class,
    JwtAuthentificationFilter.class,
    AuthEntryPoint.class,
    JsonAccessDeniedHandler.class
})
class SecurityErrorResponsesTest {
    @Autowired
    MockMvc mvc;

    @MockitoBean
    IProductService products;

    @MockitoBean
    IProductImageService images;

    @MockitoBean
    JwtService jwt;

    @MockitoBean
    UserDetailsService users;

    @MockitoBean
    AuthenticationProvider authProvider;

    @MockitoBean
    IRateLimitService rateLimits;

    private static final String ENDPOINT = "/shop-api/products";

    static Stream<Arguments> adminWrites() {
        String item = ENDPOINT + "/" + UUID.randomUUID();
        return Stream.of(
            Arguments.of(HttpMethod.POST, ENDPOINT),
            Arguments.of(HttpMethod.PUT, item),
            Arguments.of(HttpMethod.PATCH, item),
            Arguments.of(HttpMethod.DELETE, item),
            Arguments.of(HttpMethod.DELETE, item + "/images/" + UUID.randomUUID()));
    }

    @ParameterizedTest
    @MethodSource("adminWrites")
    void anonymousWriteGets401Json(HttpMethod method, String uri) throws Exception {
        mvc.perform(request(method, uri))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.message").value("Authentication required"))
            .andExpect(jsonPath("$.data").doesNotExist());

        verifyNoInteractions(products);
    }

    @ParameterizedTest
    @MethodSource("adminWrites")
    void nonAdminWriteGets403Json(HttpMethod method, String uri) throws Exception {
        mvc.perform(request(method, uri)
                .with(user("user@test.com").authorities(new SimpleGrantedAuthority("USER"))))
            .andExpect(status().isForbidden())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Access denied"));

        verifyNoInteractions(products, images);
    }

    @Test
    void adminWriteGets201() throws Exception {
        UUID id = UUID.randomUUID();
        when(products.addProduct(any())).thenReturn(id);

        mvc.perform(post(ENDPOINT)
                .with(user("admin@test.com").authorities(new SimpleGrantedAuthority("ADMIN")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Logo Tee",
                      "price": 24.90,
                      "size": "MEDIUM",
                      "weight": 0.25,
                      "description": "Cotton t-shirt",
                      "category": "TSHIRT",
                      "stock": 10
                    }
                    """)
            )
            .andExpect(status().isCreated())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.message").value("success"))
            .andExpect(jsonPath("$.data.id").value(id.toString()));
    }

    @Test
    void invalidTokenGets401Json() throws Exception {
        when(jwt.extractUsername("garbage")).thenThrow(new MalformedJwtException("bad token"));

        mvc.perform(post(ENDPOINT)
                .header("Authorization", "Bearer garbage"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Authentication required"));

        verifyNoInteractions(products);
    }

    @Test
    void expiredTokenOnPublicEndpointGets200() throws Exception {
        String token = "token";
        when(jwt.extractUsername(token)).thenThrow(new ExpiredJwtException(null, null, null));

        var res = ProductResponse.builder().page(-1).build();
        when(products.getAllProducts(anyInt(), anyInt())).thenReturn(res);

        mvc.perform(get(ENDPOINT)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.message").value("success"))
            .andExpect(jsonPath("$.data.page").value(-1));
    }

    @Test
    void anonymousProductsReadGets200() throws Exception {
        when(products.getAllProducts(anyInt(), anyInt()))
            .thenReturn(ProductResponse.builder().build());

        mvc.perform(get(ENDPOINT))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").exists())
            .andExpect(jsonPath("$.message").value("success"));
    }

    @Test
    void anonymousProductsByCategoryReadGets200() throws Exception {
        when(products.getAllProductsByCategory(eq(ProductCategory.TSHIRT), anyInt(), anyInt()))
            .thenReturn(ProductResponse.builder().build());

        mvc.perform(get(ENDPOINT + "/category/{category}", ProductCategory.TSHIRT))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").exists())
            .andExpect(jsonPath("$.message").value("success"));
    }

    @Test
    void anonymousProductByIdReadGets200() throws Exception {
        UUID id = UUID.randomUUID();
        when(products.getProductById(id)).thenReturn(ProductDto.builder().build());

        mvc.perform(get(ENDPOINT + "/{id}", id))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").exists())
            .andExpect(jsonPath("$.message").value("success"));
    }

    @Test
    void userWithRoleAdminGets403() throws Exception {
        mvc.perform(post(ENDPOINT)
                .with(user("role_admin@test.com").roles("ADMIN")))
            .andExpect(status().isForbidden())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Access denied"));

        verifyNoInteractions(products);
    }
}
