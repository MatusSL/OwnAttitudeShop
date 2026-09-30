package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;
import io.github.bucket4j.Bucket;
import org.springframework.stereotype.Service;

@Service
public class RateLimitService implements IRateLimitService {

    @Override
    public Bucket createBucket(RateLimitConfig config) {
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
