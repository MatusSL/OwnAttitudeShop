package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;

public interface IRateLimitService {
    RateLimitResult tryConsume(RateLimitConfig config, String clientId);
}