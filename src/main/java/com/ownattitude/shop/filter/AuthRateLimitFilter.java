package com.ownattitude.shop.filter;

import com.ownattitude.shop.config.RateLimitConfig;
import com.ownattitude.shop.model.RateLimitResult;
import com.ownattitude.shop.service.ratelimit.IRateLimitService;
import com.ownattitude.shop.service.ratelimit.RateLimitUnavailableException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RequiredArgsConstructor
public class AuthRateLimitFilter extends OncePerRequestFilter {
    private final IRateLimitService rateLimitService;
    private final String apiPrefix;

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        RateLimitConfig policy = resolvePolicy(request);

        if (policy == null) {
            filterChain.doFilter(request, response);
            return;
        }

        RateLimitResult result;
        try {
            result = rateLimitService.tryConsume(policy, request.getRemoteAddr());
        } catch (RateLimitUnavailableException exception) {
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType("text/plain");
            response.getWriter().write("Rate limit service unavailable");
            return;
        }

        if (result.allowed()) {
            filterChain.doFilter(request, response);
            return;
        }

        tooManyRequestsResponse(response, result);
    }

    private static void tooManyRequestsResponse(
        HttpServletResponse response,
        RateLimitResult result
    ) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(
            "Retry-After",
            Long.toString(result.retryAfterSeconds())
        );
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("text/plain");
        response.getWriter().write("Too many requests");
    }

    private RateLimitConfig resolvePolicy(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod())) {
            return null;
        }

        String path = request.getServletPath();
        if (path.isEmpty()) {
            path = request.getRequestURI().substring(request.getContextPath().length());
        }

        if (path.equals(apiPrefix + "/checkout") || path.equals(apiPrefix + "/checkout/guest")) {
            return RateLimitConfig.CHECKOUT;
        }

        if (path.equals(apiPrefix + "/auth/login")) {
            return RateLimitConfig.LOGIN;
        }

        if (path.equals(apiPrefix + "/auth/sign-up")) {
            return RateLimitConfig.SIGN_UP;
        }

        return null;
    }
}
