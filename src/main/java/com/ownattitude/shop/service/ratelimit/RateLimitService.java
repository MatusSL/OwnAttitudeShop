package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;
import io.github.bucket4j.Bucket;
import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Service
public class RateLimitService implements IRateLimitService {
    private record BucketKey(RateLimitConfig config, String clientId) {
    }

    private final ConcurrentMap<BucketKey, Bucket> buckets =
            new ConcurrentHashMap<>();

    @Override
    public RateLimitResult tryConsume(RateLimitConfig config, String clientId) {
        BucketKey key = new BucketKey(config, clientId);

        Bucket bucket = buckets.computeIfAbsent(
                key,
                ignored -> createBucket(config)
        );

        var probe = bucket.tryConsumeAndReturnRemaining(1);

        if (probe.isConsumed()) {
            return new RateLimitResult(true, 0);
        }

        long retryAfterSeconds = (long) Math.ceil(
                probe.getNanosToWaitForRefill() / 1_000_000_000.0
        );

        return new RateLimitResult(false, retryAfterSeconds);
    }


    private Bucket createBucket(RateLimitConfig config) {
        return Bucket.builder()
                .addLimit(limit -> limit
                        .capacity(config.getCapacity())
                        .refillGreedy(
                                config.getCapacity(),
                                config.getRefillPeriod()
                        ))
                .build();
    }

}
