package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;
import com.ownattitude.shop.model.RateLimitResult;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.BucketExceptions.BucketExecutionException;
import io.github.bucket4j.TimeMeter;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.*;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.cluster.api.async.RedisAdvancedClusterAsyncCommands;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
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
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class RateLimitService implements IRateLimitService {
    private static final int MAX_RETRIES = 100;
    private static final String BUCKET_TIME_SCRIPT = """
        local now = redis.call('TIME')
        return now[1] * 1000 + math.floor(now[2] / 1000)
        """;
    private final LettuceConnectionFactory connectionFactory;

    @Override
    public RateLimitResult tryConsume(RateLimitConfig config, String clientId) {
        var configuration = BucketConfiguration.builder()
            .addLimit(limit -> limit.capacity(config.getCapacity())
                .refillGreedy(config.getCapacity(), config.getRefillPeriod()))
            .build();

        byte[] key = bucketKey(config, clientId).getBytes(StandardCharsets.UTF_8);

        try (RedisConnection connection = connectionFactory.getConnection()) {
            @SuppressWarnings("unchecked")
            var commands = (RedisClusterAsyncCommands<byte[], byte[]>) connection.getNativeConnection();
            var commandTimeout = connectionFactory.getClientConfiguration().getCommandTimeout();
            // Pass the key so Redis Cluster routes TIME to the same primary as the bucket.
            RedisFuture<Long> time = commands.eval(BUCKET_TIME_SCRIPT, ScriptOutputType.INTEGER, key);
            long redisMillis = LettuceFutures.awaitOrCancel(time, commandTimeout.toNanos(), TimeUnit.NANOSECONDS);

            var builder = commands instanceof RedisAdvancedClusterAsyncCommands<byte[], byte[]> clusterCommands
                ? Bucket4jLettuce.casBasedBuilder(clusterCommands)
                : Bucket4jLettuce.casBasedBuilder((RedisAsyncCommands<byte[], byte[]>) commands);

            var manager = builder
                .clientClock(new RequestTime(TimeUnit.MILLISECONDS.toNanos(redisMillis)))
                .expirationAfterWrite(ExpirationAfterWriteStrategy
                    .basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(1)))
                .requestTimeout(commandTimeout)
                .maxRetries(MAX_RETRIES)
                .build();

            var probe = manager.builder()
                .build(key, configuration)
                .tryConsumeAndReturnRemaining(1);

            if (probe.isConsumed()) {
                return new RateLimitResult(true, 0);
            }

            long retryAfterSeconds = (long) Math.ceil(probe.getNanosToWaitForRefill() / 1_000_000_000.0);
            return new RateLimitResult(false, retryAfterSeconds);
        } catch (RuntimeException exception) {
            if (isUnavailable(exception)) {
                throw new RateLimitUnavailableException(exception);
            }
            throw exception;
        }
    }

    private static String bucketKey(RateLimitConfig config, String clientId) {
        return "ownattitude:rate-limit:v1:" + config.name() + ":"
            + config.getCapacity() + "/" + config.getRefillPeriod() + ":" + clientId;
    }

    // Reuse one Redis time sample for refill, TTL calculation, and CAS retries.
    private record RequestTime(long currentTimeNanos) implements TimeMeter {
        @Override
        public boolean isWallClockBased() {
            return true;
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

        if (exception instanceof RedisCommandExecutionException && exception.getMessage() != null) {
            // Lettuce can report these Redis reply codes without an underlying cause.
            String message = exception.getMessage();
            int separator = message.indexOf(' ');
            String code = separator < 0 ? message : message.substring(0, separator);
            if (code.equals("CLUSTERDOWN") || code.equals("MASTERDOWN")) {
                return true;
            }
        }

        if (exception instanceof BucketExecutionException
            || exception instanceof RedisException
            || exception instanceof RedisSystemException
            || exception instanceof CompletionException
            || exception instanceof ExecutionException) {
            Throwable cause = exception.getCause();
            return cause != null && cause != cause.getCause() && isUnavailable(cause);
        }
        return false;
    }
}
