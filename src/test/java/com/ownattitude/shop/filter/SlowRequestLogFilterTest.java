package com.ownattitude.shop.filter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class SlowRequestLogFilterTest {

    @Test
    void slowRequestIsLoggedAsWarning(CapturedOutput output) throws Exception {
        var filter = new SlowRequestLogFilter(Duration.ofMillis(20));

        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/products"),
            new MockHttpServletResponse(), (req, res) -> sleep(50));

        assertThat(output).contains("WARN").contains("slow_request: GET /api/v1/products -> 200");
    }

    @Test
    void fastRequestIsNotLogged(CapturedOutput output) throws Exception {
        var filter = new SlowRequestLogFilter(Duration.ofSeconds(10));

        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/products"),
            new MockHttpServletResponse(), (req, res) -> { });

        assertThat(output).doesNotContain("slow_request");
    }

    @Test
    void slowRequestIsStillLoggedWhenDownstreamThrows(CapturedOutput output) {
        var filter = new SlowRequestLogFilter(Duration.ofMillis(20));

        try {
            filter.doFilter(new MockHttpServletRequest("GET", "/boom"),
                new MockHttpServletResponse(), (req, res) -> {
                    sleep(50);
                    throw new IllegalStateException("boom");
                });
        } catch (Exception ignored) {
        }

        assertThat(output).contains("slow_request: GET /boom");
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
