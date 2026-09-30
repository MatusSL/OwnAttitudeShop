package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;

public interface IRateLimitService {
    boolean tryConsume(RateLimitConfig config, String clientId);
}