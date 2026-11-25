package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.cluster.api.async.RedisAdvancedClusterAsyncCommands;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RateLimitServiceClockTest {
    @Test
    @SuppressWarnings("unchecked")
    void refillsUsingRedisTimeRoutedByBucketKey() throws Exception {
        var factory = mock(LettuceConnectionFactory.class);
        var connection = mock(RedisConnection.class);
        var commands = (RedisAdvancedClusterAsyncCommands<byte[], byte[]>)
            mock(RedisAdvancedClusterAsyncCommands.class);
        var now = new AtomicLong(1_700_000_000_000L);
        var state = new AtomicReference<byte[]>();
        var policy = RateLimitConfig.LOGIN;
        byte[] key = ("ownattitude:rate-limit:v1:LOGIN:" + policy.getCapacity()
            + "/" + policy.getRefillPeriod() + ":client").getBytes(StandardCharsets.UTF_8);

        when(factory.getConnection()).thenReturn(connection);
        when(factory.getClientConfiguration()).thenReturn(LettuceClientConfiguration.defaultConfiguration());
        when(connection.getNativeConnection()).thenReturn(commands);
        when(commands.<Long>eval(contains("'TIME'"), eq(ScriptOutputType.INTEGER), eq(key)))
            .thenAnswer(invocation -> completed(now.get()));
        when(commands.get(key)).thenAnswer(invocation -> completed(state.get()));
        when(commands.<Boolean>eval(any(String.class), eq(ScriptOutputType.BOOLEAN),
            any(), any(byte[][].class))).thenAnswer(invocation -> {
                byte[][] args = (byte[][]) invocation.getRawArguments()[3];
                state.set(args[args.length - 2]); // The last argument is the TTL.
                return completed(true);
            });

        var firstReplica = new RateLimitService(factory);
        var secondReplica = new RateLimitService(factory);
        for (int i = 0; i < policy.getCapacity(); i++) {
            assertThat(firstReplica.tryConsume(policy, "client").allowed()).isTrue();
        }
        var exhausted = secondReplica.tryConsume(policy, "client");
        assertThat(exhausted.allowed()).isFalse();
        assertThat(exhausted.retryAfterSeconds()).isEqualTo(12);

        now.addAndGet(11_999);
        assertThat(secondReplica.tryConsume(policy, "client").allowed()).isFalse();
        now.incrementAndGet();
        assertThat(secondReplica.tryConsume(policy, "client").allowed()).isTrue();
    }

    @SuppressWarnings("unchecked")
    private static <T> RedisFuture<T> completed(T value) throws Exception {
        var future = (RedisFuture<T>) mock(RedisFuture.class);
        when(future.await(anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(future.get()).thenReturn(value);
        when(future.get(anyLong(), any(TimeUnit.class))).thenReturn(value);
        return future;
    }
}
