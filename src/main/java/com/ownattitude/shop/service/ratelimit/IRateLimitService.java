package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;
import io.github.bucket4j.Bucket;

public interface IRateLimitService {
    Bucket createBucket(RateLimitConfig config);
}
