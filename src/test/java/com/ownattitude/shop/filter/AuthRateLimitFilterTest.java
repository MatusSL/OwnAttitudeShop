package com.ownattitude.shop.filter;

import com.ownattitude.shop.config.RateLimitConfig;
import com.ownattitude.shop.model.RateLimitResult;
import com.ownattitude.shop.service.ratelimit.IRateLimitService;
import com.ownattitude.shop.service.ratelimit.RateLimitUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AuthRateLimitFilterTest {
    private static final String PREFIX = "/api/v1";

    @Test
    void protectedRequestIsRejectedWithRetryAfterWhenAllowanceIsExhausted() throws Exception {
        IRateLimitService limiter = mock(IRateLimitService.class);
        when(limiter.tryConsume(RateLimitConfig.LOGIN, "127.0.0.1"))
            .thenReturn(new RateLimitResult(false, 7));

        var response = invoke(new AuthRateLimitFilter(limiter, PREFIX), "POST", PREFIX + "/auth/login");

        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("7");
    }

    @Test
    void redisOutageFailsClosedForProtectedRequestWithServiceUnavailable() throws Exception {
        IRateLimitService limiter = mock(IRateLimitService.class);
        when(limiter.tryConsume(any(), any())).thenThrow(
            new RateLimitUnavailableException(new IllegalStateException("Redis unavailable")));

        var response = invoke(new AuthRateLimitFilter(limiter, PREFIX), "POST", PREFIX + "/checkout/guest");

        assertThat(response.getStatus()).isEqualTo(503);
    }

    @Test
    void unrelatedRequestPassesDuringRedisOutageWithoutCallingLimiter() throws Exception {
        IRateLimitService limiter = mock(IRateLimitService.class);
        when(limiter.tryConsume(any(), any())).thenThrow(
            new RateLimitUnavailableException(new IllegalStateException("Redis unavailable")));
        var filter = new AuthRateLimitFilter(limiter, PREFIX);
        var request = request("GET", PREFIX + "/products");
        var response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> continued.set(true));

        assertThat(continued).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        verifyNoInteractions(limiter);
    }

    private static MockHttpServletResponse invoke(AuthRateLimitFilter filter, String method, String path)
        throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(request(method, path), response, (req, res) -> { });
        return response;
    }

    private static MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        request.setRemoteAddr("127.0.0.1");
        return request;
    }
}
