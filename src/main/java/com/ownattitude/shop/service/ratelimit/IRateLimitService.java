package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;
import com.ownattitude.shop.model.RateLimitResult;

public interface IRateLimitService {
    RateLimitResult tryConsume(RateLimitConfig config, String clientId);
}