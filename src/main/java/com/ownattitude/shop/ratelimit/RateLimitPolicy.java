package com.ownattitude.shop.ratelimit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.time.Duration;

@Getter
@RequiredArgsConstructor
public enum RateLimitPolicy {
    LOGIN(5, Duration.ofMinutes(1)),
    SIGN_UP(3, Duration.ofMinutes(10));

    private final long capacity;
    private final Duration refillPeriod;
}
