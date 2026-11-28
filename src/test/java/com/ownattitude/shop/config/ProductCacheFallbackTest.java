package com.ownattitude.shop.config;

import io.lettuce.core.RedisCommandExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisScriptingCommands;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class ProductCacheFallbackTest {
    private static final String DETAIL = "product-detail-v1";
    private static final String LIST = "product-list-v1";
    private static final String RESOLVER = "productCacheResolver";

    @Test
    void failedReadSkipsPopulationEvenIfBypassExpiresDuringLoad() {
        var clock = new AtomicLong();
        Cache detail = mockCache(DETAIL);
        Cache list = mockCache(LIST);
        when(detail.get("first")).thenThrow(new QueryTimeoutException("Redis read timed out"));

        try (var context = application(clock, detail, list)) {
            var catalog = context.getBean(Catalog.class);
            String result = catalog.detail("first", () -> {
                assertThat(catalog.list("page")).isEqualTo("list");
                verify(list, never()).get("page");
                verify(list, never()).put("page", "list");
                clock.addAndGet(Duration.ofSeconds(5).toNanos());
            });

            assertThat(result).isEqualTo("detail");
            verify(detail).get("first");
            verify(detail, never()).put("first", "detail");

            assertThat(catalog.list("page")).isEqualTo("list");
            verify(list).get("page");
            verify(list).put("page", "list");
        }
    }

    @Test
    void keepsEvictionsActiveAndLogsOnlyOnceDuringBypass(CapturedOutput output) {
        var clock = new AtomicLong();
        Cache detail = mockCache(DETAIL);
        when(detail.get("first")).thenThrow(new QueryTimeoutException("Redis read timed out"));
        var scripts = failedEvictions(new QueryTimeoutException("Redis eviction timed out"));

        try (var context = application(clock, detail, mockCache(LIST), scripts)) {
            var catalog = context.getBean(Catalog.class);
            assertThat(catalog.detail("first", () -> {})).isEqualTo("detail");
            catalog.evict("first");
            catalog.evict("first");

            assertThat(output.getAll()).containsOnlyOnce("bypassing catalog cache reads and population");
            assertThat(output.getAll()).containsOnlyOnce("catalog_cache_eviction_failed");
        }
    }

    @Test
    void evictionDeniedByRedisDoesNotFailMutationWithoutAnOuterTransaction(CapturedOutput output) {
        Cache detail = mockCache(DETAIL);
        var scripts = failedEvictions(new RedisCommandExecutionException("NOPERM No permissions for DEL"));

        try (var context = application(new AtomicLong(), detail, mockCache(LIST), scripts)) {
            assertThat(context.getBean(Catalog.class).evict("first")).isEqualTo("saved");
            verify(scripts).eval(any(byte[].class), eq(ReturnType.INTEGER), eq(2), any(byte[][].class));
            assertThat(output.getAll()).contains("catalog_cache_eviction_failed", "NOPERM");
        }
    }

    @Test
    void evictionDeniedByRedisDoesNotEscapeAfterCommit(CapturedOutput output) {
        Cache detail = mockCache(DETAIL);
        var scripts = failedEvictions(new RedisCommandExecutionException("NOPERM No permissions for DEL"));

        try (var context = application(new AtomicLong(), detail, mockCache(LIST), scripts)) {
            TransactionSynchronizationManager.initSynchronization();
            try {
                assertThat(context.getBean(Catalog.class).evict("first")).isEqualTo("saved");
                verify(scripts, never()).eval(any(byte[].class), eq(ReturnType.INTEGER), eq(2), any(byte[][].class));
                TransactionSynchronizationUtils.triggerAfterCommit();
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
            verify(scripts).eval(any(byte[].class), eq(ReturnType.INTEGER), eq(2), any(byte[][].class));
            assertThat(output.getAll()).contains("catalog_cache_eviction_failed", "NOPERM");
        }
    }

    @Test
    void serializationErrorsStillPropagate() {
        Cache detail = mockCache(DETAIL);
        var failure = new SerializationException("bad Redis payload");
        when(detail.get("first")).thenThrow(failure);

        try (var context = application(new AtomicLong(), detail, mockCache(LIST))) {
            var catalog = context.getBean(Catalog.class);
            assertThatThrownBy(() -> catalog.detail("first", () -> {})).isSameAs(failure);
        }
    }

    private static Cache mockCache(String name) {
        Cache cache = mock(Cache.class);
        when(cache.getName()).thenReturn(name);
        return cache;
    }

    private static RedisScriptingCommands failedEvictions(RuntimeException failure) {
        var scripts = mock(RedisScriptingCommands.class);
        when(scripts.eval(any(byte[].class), eq(ReturnType.INTEGER), eq(2), any(byte[][].class))).thenThrow(failure);
        return scripts;
    }

    private static AnnotationConfigApplicationContext application(AtomicLong clock, Cache detail, Cache list) {
        return application(clock, detail, list, mock(RedisScriptingCommands.class));
    }

    private static AnnotationConfigApplicationContext application(
            AtomicLong clock, Cache detail, Cache list, RedisScriptingCommands scripts) {
        var manager = mock(CacheManager.class);
        when(manager.getCache(DETAIL)).thenReturn(detail);
        when(manager.getCache(LIST)).thenReturn(list);
        var connection = mock(RedisConnection.class);
        when(connection.scriptingCommands()).thenReturn(scripts);
        var connectionFactory = mock(RedisConnectionFactory.class);
        when(connectionFactory.getConnection()).thenReturn(connection);

        var context = new AnnotationConfigApplicationContext();
        context.registerBean(CacheManager.class, () -> manager);
        context.registerBean(RedisConnectionFactory.class, () -> connectionFactory);
        context.registerBean(ProductCacheConfig.class, () -> new ProductCacheConfig(clock::get));
        context.registerBean(Catalog.class);
        context.refresh();
        return context;
    }

    static class Catalog {
        @Cacheable(cacheNames = DETAIL, key = "#p0", cacheResolver = RESOLVER)
        public String detail(String key, Runnable load) {
            load.run();
            return "detail";
        }

        @Cacheable(cacheNames = LIST, key = "#p0", cacheResolver = RESOLVER)
        public String list(String key) {
            return "list";
        }

        @CacheEvict(cacheNames = DETAIL, key = "#p0", cacheResolver = RESOLVER)
        public String evict(String key) {
            return "saved";
        }
    }
}
