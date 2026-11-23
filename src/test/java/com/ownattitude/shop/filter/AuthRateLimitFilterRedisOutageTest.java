package com.ownattitude.shop.filter;

import com.ownattitude.shop.service.ratelimit.IRateLimitService;
import com.ownattitude.shop.service.ratelimit.RateLimitService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class AuthRateLimitFilterRedisOutageTest {
    @Test
    void startsWithoutRedisAndReturns503OnlyForProtectedRequests() throws Exception {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("unavailable-redis", Map.of(
                "spring.data.redis.host", "127.0.0.1",
                "spring.data.redis.port", 1,
                "spring.data.redis.connect-timeout", Duration.ofMillis(200),
                "spring.data.redis.timeout", Duration.ofMillis(200))));
            context.register(RateLimitTestApplication.class);
            context.refresh(); // Redis connectivity is deliberately not required for application startup.

            IRateLimitService limiter = context.getBean(IRateLimitService.class);
            var filter = new AuthRateLimitFilter(limiter, "/api/v1");

            var protectedResponse = new MockHttpServletResponse();
            filter.doFilter(request("POST", "/api/v1/checkout/guest"), protectedResponse,
                (request, response) -> { });
            assertThat(protectedResponse.getStatus()).isEqualTo(503);

            var unrelatedResponse = new MockHttpServletResponse();
            AtomicBoolean continued = new AtomicBoolean();
            filter.doFilter(request("GET", "/api/v1/products"), unrelatedResponse,
                (request, response) -> continued.set(true));
            assertThat(continued).isTrue();
            assertThat(unrelatedResponse.getStatus()).isEqualTo(200);
        }
    }

    private static MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        request.setRemoteAddr("127.0.0.1");
        return request;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
        "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration"
    })
    @Import(RateLimitService.class)
    static class RateLimitTestApplication {
    }
}
