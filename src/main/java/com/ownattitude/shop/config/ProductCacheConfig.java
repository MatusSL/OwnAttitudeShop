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
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableCaching
class ProductCacheConfig implements CachingConfigurer {
    private static final String PRODUCT_DETAIL = ProductDetailCacheGeneration.CACHE_NAME;
    private static final String PRODUCT_CATEGORY = "product-category-v1";
    private static final String PRODUCT_LIST = "product-list-v1";
    private static final Set<String> PRODUCT_CACHES = Set.of(PRODUCT_DETAIL, PRODUCT_CATEGORY, PRODUCT_LIST);
    private static final long BYPASS_NANOS = Duration.ofSeconds(5).toNanos();
    private final LongSupplier nanoTime;
    private final AtomicLong bypassUntil;
    private final AtomicLong evictionLogUntil;

    ProductCacheConfig() {
        this(System::nanoTime);
    }

    ProductCacheConfig(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        long now = nanoTime.getAsLong();
        this.bypassUntil = new AtomicLong(now);
        this.evictionLogUntil = new AtomicLong(now);
    }

    @Bean
    RedisCacheManagerBuilderCustomizer productDetailCache(RedisConnectionFactory connectionFactory) {
        RedisCacheConfiguration productDetailConfiguration = RedisCacheConfiguration.defaultCacheConfig()
            .computePrefixWith(name -> PRODUCT_DETAIL.equals(name)
                ? ProductDetailCacheGeneration.CACHE_PREFIX : "ownattitude:" + name + "::")
            .entryTtl(ProductDetailCacheGeneration.TTL)
            .disableCachingNullValues()
            .serializeValuesWith(RedisSerializationContext.SerializationPair
                .fromSerializer(ProductDetailCacheGeneration.SERIALIZER));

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
    ProductDetailCacheGeneration productDetailCacheGeneration(RedisConnectionFactory connectionFactory) {
        return new ProductDetailCacheGeneration(connectionFactory);
    }

    @Bean
    CacheResolver productCacheResolver(CacheManager cacheManager, ProductDetailCacheGeneration generations) {
        return context -> context.getOperation().getCacheNames().stream()
            .map(name -> catalogCache(Objects.requireNonNull(cacheManager.getCache(name), name), generations))
            .toList();
    }

    private Cache catalogCache(Cache cache, ProductDetailCacheGeneration generations) {
        boolean isDetail = PRODUCT_DETAIL.equals(cache.getName());
        // Spring uses the same resolved cache for lookup and population within one invocation.
        return new TransactionAwareCacheDecorator(cache) {
            private boolean skipPopulation;
            private byte[] generation;

            @Override
            public ValueWrapper get(Object key) {
                if (isBypassing()) {
                    skipPopulation = true;
                    return null;
                }
                try {
                    ValueWrapper hit = cache.get(key);
                    if (hit == null && isDetail) {
                        generation = generations.capture(key);
                    }
                    return hit;
                } catch (RuntimeException e) {
                    handleFailure(e, getTargetCache(), key, "read");
                    skipPopulation = true;
                    return null;
                }
            }

            @Override
            public void put(Object key, Object value) {
                if (!skipPopulation && !isBypassing()) {
                    if (!isDetail) {
                        cache.put(key, value);
                    } else if (generation != null && value != null) {
                        generations.populate(key, (ProductDto) value, generation);
                    }
                }
            }

            @Override
            public void evict(Object key) {
                if (TransactionSynchronizationManager.isSynchronizationActive()) {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            evictAfterMutation(key);
                        }
                    });
                } else {
                    evictAfterMutation(key);
                }
            }

            private void evictAfterMutation(Object key) {
                try {
                    if (isDetail) {
                        generations.evict(key);
                    } else {
                        cache.evict(key);
                    }
                } catch (RuntimeException error) {
                    handleEvictionFailure(error, cache, key);
                }
            }
        };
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
                handleEvictionFailure(e, cache, key);
            }

            @Override
            public void handleCacheClearError(RuntimeException e, Cache cache) {
                throw e;
            }
        };
    }

    private void handleFailure(RuntimeException error, Cache cache, Object key, String operation) {
        if (!PRODUCT_CACHES.contains(cache.getName()) || !isConnectivityFailure(error)) {
            throw error;
        }
        if (startWindow(bypassUntil)) {
            log.warn("Redis cache {} {} failed for key {} ({}); bypassing catalog cache reads and population for 5 seconds",
                cache.getName(), operation, key, error.getClass().getSimpleName());
        }
    }

    private void handleEvictionFailure(RuntimeException error, Cache cache, Object key) {
        if (!PRODUCT_CACHES.contains(cache.getName())) {
            throw error;
        }
        if (isConnectivityFailure(error)) {
            startWindow(bypassUntil);
        }
        if (startWindow(evictionLogUntil)) {
            log.error("catalog_cache_eviction_failed: Redis cache {} key {}; mutation committed; entry may remain until TTL",
                cache.getName(), key, error);
        }
    }

    private boolean startWindow(AtomicLong deadline) {
        long now = nanoTime.getAsLong();
        long previous = deadline.getAndUpdate(until -> now - until >= 0 ? now + BYPASS_NANOS : until);
        return now - previous >= 0;
    }

    private boolean isBypassing() {
        return nanoTime.getAsLong() - bypassUntil.get() < 0;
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
