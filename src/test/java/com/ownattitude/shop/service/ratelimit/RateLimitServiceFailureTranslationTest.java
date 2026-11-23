package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;
import io.github.bucket4j.BucketExceptions.BucketExecutionException;
import io.lettuce.core.RedisCommandTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RateLimitServiceFailureTranslationTest {
    @Test
    void translatesWrappedRedisConnectionTimeoutIntoUnavailableException() {
        var factory = mock(LettuceConnectionFactory.class);
        var timeout = new RedisCommandTimeoutException("Redis command timed out");
        when(factory.getConnection()).thenThrow(
            new RedisConnectionFailureException("Unable to connect to Redis", timeout));
        IRateLimitService service = new RateLimitService(factory);

        assertThatThrownBy(() -> service.tryConsume(RateLimitConfig.LOGIN, "client"))
            .isInstanceOf(RateLimitUnavailableException.class)
            .hasCauseInstanceOf(RedisConnectionFailureException.class)
            .cause()
            .hasCause(timeout);
    }

    @Test
    void propagatesArbitraryProgrammingErrorsUnchanged() {
        var factory = mock(LettuceConnectionFactory.class);
        var programmingError = new IllegalStateException("unexpected programming error");
        when(factory.getConnection()).thenThrow(programmingError);
        IRateLimitService service = new RateLimitService(factory);

        assertThatThrownBy(() -> service.tryConsume(RateLimitConfig.LOGIN, "client"))
            .isSameAs(programmingError)
            .isNotInstanceOf(RateLimitUnavailableException.class);
    }

    @Test
    void propagatesCauseLessBucketExecutionFailureWithoutClassifyingItAsOutage() {
        var factory = mock(LettuceConnectionFactory.class);
        var bucketFailure = new BucketExecutionException("CAS operation failed after retries");
        when(factory.getConnection()).thenThrow(bucketFailure);
        IRateLimitService service = new RateLimitService(factory);

        assertThatThrownBy(() -> service.tryConsume(RateLimitConfig.LOGIN, "client"))
            .isSameAs(bucketFailure)
            .isNotInstanceOf(RateLimitUnavailableException.class);
    }
}
