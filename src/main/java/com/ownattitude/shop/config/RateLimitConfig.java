package com.ownattitude.shop.config;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.time.Duration;

@Getter
@RequiredArgsConstructor
public enum RateLimitConfig {
    LOGIN(5, Duration.ofMinutes(1)),
    SIGN_UP(3, Duration.ofMinutes(10)),
    CHECKOUT(10, Duration.ofMinutes(1));

    private final long capacity;
    private final Duration refillPeriod;
}
