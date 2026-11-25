package com.ownattitude.shop.service.ratelimit;

import com.ownattitude.shop.config.RateLimitConfig;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.api.async.RedisAsyncCommands;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = RateLimitRedisIntegrationTest.RateLimitTestApplication.class)
@Testcontainers(disabledWithoutDocker = true)
class RateLimitRedisIntegrationTest {
    @Container
    static final GenericContainer<?> redis =
        new GenericContainer<>(DockerImageName.parse("redis:8-alpine")).withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @Autowired IRateLimitService limiter;
    @Autowired StringRedisTemplate redisTemplate;
    @Autowired LettuceConnectionFactory connectionFactory;

    @Test
    void independentlyConstructedApplicationContextsShareAllowanceAtomically() throws Exception {
        try (var secondContext = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            secondContext.getEnvironment().getPropertySources().addFirst(
                new org.springframework.core.env.MapPropertySource("redis", java.util.Map.of(
                    "spring.data.redis.host", redis.getHost(),
                    "spring.data.redis.port", redis.getMappedPort(6379))));
            secondContext.register(RateLimitTestApplication.class);
            secondContext.refresh();

            IRateLimitService secondLimiter = secondContext.getBean(IRateLimitService.class);
            String client = "integration-shared-" + java.util.UUID.randomUUID();
            List<Boolean> outcomes = new CopyOnWriteArrayList<>();
            var start = new CountDownLatch(1);
            try (var executor = Executors.newFixedThreadPool(20)) {
                for (int i = 0; i < 20; i++) {
                    final IRateLimitService target = (i % 2 == 0) ? limiter : secondLimiter;
                    executor.submit(() -> {
                        try {
                            start.await();
                            outcomes.add(target.tryConsume(RateLimitConfig.LOGIN, client).allowed());
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                        }
                    });
                }
                start.countDown();
            }
            assertThat(outcomes).hasSize(20);
            assertThat(outcomes.stream().filter(Boolean::booleanValue)).hasSize((int) RateLimitConfig.LOGIN.getCapacity());
        }
    }

    @Test
    void changedPolicyUsesNewQuotaForClientWithExistingBucket() {
        String client = "integration-policy-change-" + java.util.UUID.randomUUID();
        var previousPolicy = BucketConfiguration.builder()
            .addLimit(limit -> limit.capacity(1).refillGreedy(1, Duration.ofMinutes(1)))
            .build();
        String oldKey = "ownattitude:rate-limit:v1:LOGIN:1/PT1M:" + client;

        try (var connection = connectionFactory.getConnection()) {
            @SuppressWarnings("unchecked")
            var commands = (RedisAsyncCommands<byte[], byte[]>) connection.getNativeConnection();
            var oldBucket = Bucket4jLettuce.casBasedBuilder(commands).build().builder()
                .build(oldKey.getBytes(StandardCharsets.UTF_8), previousPolicy);
            assertThat(oldBucket.tryConsume(1)).isTrue();
            assertThat(oldBucket.tryConsume(1)).isFalse();
        }

        for (int i = 0; i < RateLimitConfig.LOGIN.getCapacity(); i++) {
            assertThat(limiter.tryConsume(RateLimitConfig.LOGIN, client).allowed()).isTrue();
        }
        assertThat(limiter.tryConsume(RateLimitConfig.LOGIN, client).allowed()).isFalse();
        assertThat(redisTemplate.hasKey(oldKey)).isTrue();
    }

    @Test
    void clientsAndPoliciesHaveIndependentAllowances() {
        String client = "integration-isolation-" + java.util.UUID.randomUUID();
        for (int i = 0; i < RateLimitConfig.LOGIN.getCapacity(); i++) {
            assertThat(limiter.tryConsume(RateLimitConfig.LOGIN, client).allowed()).isTrue();
        }
        assertThat(limiter.tryConsume(RateLimitConfig.LOGIN, client).allowed()).isFalse();
        assertThat(limiter.tryConsume(RateLimitConfig.LOGIN, client + "-other").allowed()).isTrue();
        assertThat(limiter.tryConsume(RateLimitConfig.SIGN_UP, client).allowed()).isTrue();
    }

    @Test
    void idleBucketExpiresWithinBoundAndRefillsAfterExpiry() throws InterruptedException {
        String client = "integration-expiry-" + java.util.UUID.randomUUID();
        long startedAt = System.nanoTime();
        for (int i = 0; i < RateLimitConfig.LOGIN.getCapacity(); i++) {
            assertThat(limiter.tryConsume(RateLimitConfig.LOGIN, client).allowed()).isTrue();
        }
        assertThat(limiter.tryConsume(RateLimitConfig.LOGIN, client).allowed()).isFalse();
        String key = "ownattitude:rate-limit:v1:LOGIN:" + RateLimitConfig.LOGIN.getCapacity()
            + "/" + RateLimitConfig.LOGIN.getRefillPeriod() + ":" + client;
        Duration refillPeriod = RateLimitConfig.LOGIN.getRefillPeriod();
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        long remainingRefillMillis = refillPeriod.toMillis() - elapsedMillis;
        long ttlMillis = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);
        long expiryCushionMillis = 2_000;

        assertThat(redisTemplate.hasKey(key)).isTrue();
        assertThat(ttlMillis)
            .as("bucket TTL must cover its remaining time-to-refill; expiration may add a small cushion")
            .isGreaterThanOrEqualTo(Math.max(0, remainingRefillMillis - expiryCushionMillis))
            .isLessThanOrEqualTo(refillPeriod.toMillis() + expiryCushionMillis);

        long deadline = System.nanoTime() + refillPeriod.plusMillis(expiryCushionMillis).toNanos();
        while (Boolean.TRUE.equals(redisTemplate.hasKey(key)) && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        long totalElapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        assertThat(redisTemplate.hasKey(key)).isFalse();
        assertThat(totalElapsedMillis)
            .as("idle bucket must not expire materially before its refill period")
            .isGreaterThanOrEqualTo(refillPeriod.toMillis() - expiryCushionMillis);
        assertThat(limiter.tryConsume(RateLimitConfig.LOGIN, client).allowed()).isTrue();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
        "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration"
    })
    @org.springframework.context.annotation.Import(RateLimitService.class)
    static class RateLimitTestApplication {
    }
}
