package com.ownattitude.shop.config;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.response.ProductResponse;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.CacheResolver;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableCaching
class ProductCacheConfig implements CachingConfigurer {
    private static final String PRODUCT_DETAIL = "product-detail-v1";
    private static final String PRODUCT_CATEGORY = "product-category-v1";
    private static final String PRODUCT_LIST = "product-list-v1";

    @Bean
    RedisCacheManagerBuilderCustomizer productDetailCache(RedisConnectionFactory connectionFactory) {
        RedisCacheConfiguration productDetailConfiguration = RedisCacheConfiguration.defaultCacheConfig()
            .computePrefixWith(name -> "ownattitude:" + name + "::")
            .entryTtl(Duration.ofSeconds(30))
            .disableCachingNullValues()
            .serializeValuesWith(RedisSerializationContext.SerializationPair
                .fromSerializer(new JacksonJsonRedisSerializer<>(ProductDto.class)));

        RedisCacheConfiguration productResponseConfiguration = productDetailConfiguration.serializeValuesWith(
            RedisSerializationContext.SerializationPair
                .fromSerializer(new JacksonJsonRedisSerializer<>(ProductResponse.class)));

        return builder -> builder
            .cacheWriter(RedisCacheWriter.create(
                connectionFactory,
                RedisCacheWriter.RedisCacheWriterConfigurer::immediateWrites
            ))
            .withCacheConfiguration(PRODUCT_DETAIL, productDetailConfiguration)
            .withCacheConfiguration(PRODUCT_CATEGORY, productResponseConfiguration)
            .withCacheConfiguration(PRODUCT_LIST, productResponseConfiguration);
    }

    @Bean
    CacheResolver productDetailCacheResolver(CacheManager cacheManager) {
        Cache cache = Objects.requireNonNull(cacheManager.getCache(PRODUCT_DETAIL));
        Cache transactionalCache = new TransactionAwareCacheDecorator(cache) {
            @Override
            public void put(Object key, Object value) {
                getTargetCache().put(key, value);
            }

            @Override
            public void evict(Object key) {
                if (TransactionSynchronizationManager.isSynchronizationActive()) {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            try {
                                getTargetCache().evict(key);
                            } catch (RuntimeException e) {
                                handleFailure(e, getTargetCache(), key, "evict");
                            }
                        }
                    });
                } else {
                    getTargetCache().evict(key);
                }
            }
        };
        return context -> List.of(transactionalCache);
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
                handleFailure(e, cache, key, "read");
            }

            @Override
            public void handleCachePutError(RuntimeException e, Cache cache, Object key, Object value) {
                handleFailure(e, cache, key, "populate");
            }

            @Override
            public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
                handleFailure(e, cache, key, "evict");
            }

            @Override
            public void handleCacheClearError(RuntimeException e, Cache cache) {
                throw e;
            }
        };
    }

    private static void handleFailure(RuntimeException error, Cache cache, Object key, String operation) {
        if (!isExpectedCache(cache) || !isConnectivityFailure(error)) {
            throw error;
        }
        log.warn("Redis cache {} {} failed for key {}; using database/TTL fallback",
            cache.getName(), operation, key, error);
    }

    private static boolean isExpectedCache(Cache cache) {
        List<String> caches = List.of(PRODUCT_DETAIL, PRODUCT_CATEGORY, PRODUCT_LIST);
        return caches.contains(cache.getName());
    }

    private static boolean isConnectivityFailure(Throwable error) {
        boolean connectivityFailure = false;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SerializationException) {
                return false;
            }
            if (cause instanceof RedisConnectionFailureException
                || cause instanceof RedisConnectionException
                || cause instanceof RedisCommandTimeoutException
                || cause instanceof QueryTimeoutException
                || cause instanceof SocketException
                || cause instanceof SocketTimeoutException) {
                connectivityFailure = true;
            }
        }
        return connectivityFailure;
    }
}
