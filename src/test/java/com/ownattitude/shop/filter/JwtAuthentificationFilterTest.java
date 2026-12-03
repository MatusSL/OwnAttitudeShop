package com.ownattitude.shop.filter;

import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.enums.Role;
import com.ownattitude.shop.service.jwt.JwtService;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class JwtAuthentificationFilterTest {
    private static final SecretKey KEY = Jwts.SIG.HS256.key().build();

    private final UserDetailsService users = Mockito.mock(UserDetailsService.class);
    private final JwtAuthentificationFilter filter = new JwtAuthentificationFilter(new JwtService(KEY), users);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void expiredTokenContinuesAsAnonymous() throws Exception {
        // Arrange: a correctly signed token that expired an hour ago
        String token = Jwts.builder()
            .subject("a@b.c")
            .expiration(new Date(System.currentTimeMillis() - 3_600_000))
            .signWith(KEY)
            .compact();
        var request = new MockHttpServletRequest("GET", "//api/v1/products");
        request.addHeader("Authorization", "Bearer " + token);
        var response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        // Act
        filter.doFilter(request, response, (req, res) -> continued.set(true));

        // Assert
        assertThat(continued).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void wrongKeyContinuesAsAnonymous() throws Exception {
        SecretKey wrongKey = Jwts.SIG.HS256.key().build();
        String token = Jwts.builder()
            .subject("a@b.c")
            .expiration(new Date(System.currentTimeMillis() + 3_600_000))
            .signWith(wrongKey)
            .compact();

        var request = new MockHttpServletRequest("GET", "/api/v1/products");
        request.addHeader("Authorization", "Bearer " + token);
        var response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> continued.set(true));

        assertThat(continued).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void nonJwtContinuesAsAnonymous() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/products");
        request.addHeader("Authorization", "Bearer ###garbage###");
        var response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> continued.set(true));

        assertThat(continued).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void noUserContinuesAsAnonymous() throws Exception {
        String token = Jwts.builder()
            .subject("a@b.c")
            .expiration(new Date(System.currentTimeMillis() - 3_600_000))
            .signWith(KEY)
            .compact();

        Mockito.when(users.loadUserByUsername("a@b.c")).thenThrow(UsernameNotFoundException.class);

        var request = new MockHttpServletRequest("GET", "/api/v1/products");
        request.addHeader("Authorization", "Bearer " + token);
        var response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> continued.set(true));

        assertThat(continued).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void happyPathForFoundUserByToken() throws Exception {
        String token = Jwts.builder()
            .subject("a@b.c")
            .expiration(new Date(System.currentTimeMillis() + 3_600_000))
            .signWith(KEY)
            .compact();

        var user = User.builder()
            .email("a@b.c")
            .role(Role.USER)
            .build();

        var request = new MockHttpServletRequest("GET", "/api/v1/products");
        request.addHeader("Authorization", "Bearer " + token);
        var response = new MockHttpServletResponse();
        var continued = new AtomicBoolean();

        Mockito.when(users.loadUserByUsername("a@b.c")).thenReturn(user);

        filter.doFilter(request, response, (req, res) -> continued.set(true));

        assertThat(continued).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.getName()).isEqualTo("a@b.c");
    }
}
