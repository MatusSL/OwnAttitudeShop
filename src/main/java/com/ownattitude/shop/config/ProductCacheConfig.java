package com.ownattitude.shop.config;

import com.ownattitude.shop.dto.ProductDto;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@EnableCaching
class ProductCacheConfig {
    
    @Bean
    RedisCacheManagerBuilderCustomizer productDetailCache() {
        return builder -> builder.withCacheConfiguration(
            "product-detail-v1",
            RedisCacheConfiguration.defaultCacheConfig()
                .computePrefixWith(name -> "ownattitude:" + name + "::")
                .entryTtl(Duration.ofSeconds(30))
                .disableCachingNullValues()
                .serializeValuesWith(RedisSerializationContext.SerializationPair
                    .fromSerializer(new JacksonJsonRedisSerializer<>(ProductDto.class)))
        );
    }
}