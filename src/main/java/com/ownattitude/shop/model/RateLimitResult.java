package com.ownattitude.shop.model;

public record RateLimitResult(
    boolean allowed,
    long retryAfterSeconds
) {
}