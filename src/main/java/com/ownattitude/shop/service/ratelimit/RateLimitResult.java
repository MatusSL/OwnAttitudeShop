package com.ownattitude.shop.service.ratelimit;

public record RateLimitResult(
        boolean allowed,
        long retryAfterSeconds
) {
}