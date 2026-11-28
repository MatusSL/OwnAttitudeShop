package com.ownattitude.shop.config;

import com.ownattitude.shop.dto.ProductDto;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

final class ProductDetailCacheGeneration {
    static final String CACHE_NAME = "product-detail-v1";
    static final String CACHE_PREFIX = "ownattitude:" + CACHE_NAME + "::";
    static final Duration TTL = Duration.ofSeconds(30);
    static final JacksonJsonRedisSerializer<ProductDto> SERIALIZER = new JacksonJsonRedisSerializer<>(ProductDto.class);

    private static final byte[] CAPTURE = bytes("""
        local generation = redis.call('GET', KEYS[1])
        if generation then
            return generation
        end
        redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
        return ARGV[1]
        """);
    private static final byte[] POPULATE = bytes("""
        if redis.call('GET', KEYS[2]) ~= ARGV[1] then
            return 0
        end
        redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
        return 1
        """);
    private static final byte[] EVICT = bytes("return redis.call('DEL', KEYS[1], KEYS[2])");
    private static final byte[] TTL_MILLIS = bytes(Long.toString(TTL.toMillis()));

    private final RedisConnectionFactory connectionFactory;

    ProductDetailCacheGeneration(RedisConnectionFactory connectionFactory) {
        this.connectionFactory = connectionFactory;
    }

    byte[] capture(Object key) {
        String dataKey = CACHE_PREFIX + key;
        try (var connection = connectionFactory.getConnection()) {
            return connection.scriptingCommands().eval(CAPTURE, ReturnType.VALUE, 1,
                generationKey(dataKey), bytes(UUID.randomUUID().toString()), TTL_MILLIS);
        }
    }

    void populate(Object key, ProductDto value, byte[] generation) {
        String dataKey = CACHE_PREFIX + key;
        byte[] payload = SERIALIZER.serialize(value);
        try (var connection = connectionFactory.getConnection()) {
            connection.scriptingCommands().eval(POPULATE, ReturnType.INTEGER, 2,
                bytes(dataKey), generationKey(dataKey), generation, payload, TTL_MILLIS);
        }
    }

    void evict(Object key) {
        String dataKey = CACHE_PREFIX + key;
        try (var connection = connectionFactory.getConnection()) {
            connection.scriptingCommands().eval(EVICT, ReturnType.INTEGER, 2,
                bytes(dataKey), generationKey(dataKey));
        }
    }

    private static byte[] generationKey(String dataKey) {
        // Hash the entire existing data key as the tag so Redis Cluster puts both keys in the same slot.
        return bytes("ownattitude:product-detail-v1-generation::{" + dataKey + "}");
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
