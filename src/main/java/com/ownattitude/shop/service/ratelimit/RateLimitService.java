package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;
import com.ownattitude.shop.model.RateLimitResult;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.BucketExceptions.BucketExecutionException;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.RedisBusyException;
import io.lettuce.core.RedisCommandInterruptedException;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisLoadingException;
import io.lettuce.core.RedisReadOnlyException;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.cluster.api.async.RedisAdvancedClusterAsyncCommands;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

@Service
@RequiredArgsConstructor
public class RateLimitService implements IRateLimitService {
    private static final int MAX_RETRIES = 100;
    private final LettuceConnectionFactory connectionFactory;

    @Override
    public RateLimitResult tryConsume(RateLimitConfig config, String clientId) {
        var configuration = BucketConfiguration.builder()
            .addLimit(limit -> limit
                .capacity(config.getCapacity())
                .refillGreedy(config.getCapacity(), config.getRefillPeriod()))
            .build();
        byte[] key = ("ownattitude:rate-limit:v1:" + config.name() + ":" + clientId)
            .getBytes(StandardCharsets.UTF_8);

        try (RedisConnection connection = connectionFactory.getConnection()) {
            Object commands = connection.getNativeConnection();
            @SuppressWarnings("unchecked")
            var builder = commands instanceof RedisAdvancedClusterAsyncCommands<?, ?>
                ? Bucket4jLettuce.casBasedBuilder((RedisAdvancedClusterAsyncCommands<byte[], byte[]>) commands)
                : Bucket4jLettuce.casBasedBuilder((RedisAsyncCommands<byte[], byte[]>) commands);
            var manager = builder
                .expirationAfterWrite(ExpirationAfterWriteStrategy
                    .basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(1)))
                .requestTimeout(connectionFactory.getClientConfiguration().getCommandTimeout())
                .maxRetries(MAX_RETRIES)
                .build();
            var probe = manager.builder().build(key, configuration).tryConsumeAndReturnRemaining(1);

            if (probe.isConsumed()) {
                return new RateLimitResult(true, 0);
            }

            long retryAfterSeconds = (long) Math.ceil(
                probe.getNanosToWaitForRefill() / 1_000_000_000.0
            );
            return new RateLimitResult(false, retryAfterSeconds);
        } catch (RuntimeException exception) {
            if (isUnavailable(exception)) {
                throw new RateLimitUnavailableException(exception);
            }
            throw exception;
        }
    }

    private static boolean isUnavailable(Throwable exception) {
        if (exception instanceof RedisConnectionFailureException
            || exception instanceof QueryTimeoutException
            || exception instanceof RedisConnectionException
            || exception instanceof RedisCommandTimeoutException
            || exception instanceof RedisCommandInterruptedException
            || exception instanceof RedisLoadingException
            || exception instanceof RedisBusyException
            || exception instanceof RedisReadOnlyException
            || exception instanceof io.github.bucket4j.TimeoutException
            || exception instanceof java.util.concurrent.TimeoutException
            || exception instanceof IOException
            || exception instanceof InterruptedException) {
            return true;
        }
        if (exception instanceof BucketExecutionException || exception instanceof RedisException
            || exception instanceof RedisSystemException || exception instanceof CompletionException
            || exception instanceof ExecutionException) {
            Throwable cause = exception.getCause();
            return cause != null && cause != cause.getCause() && isUnavailable(cause);
        }
        return false;
    }
}
