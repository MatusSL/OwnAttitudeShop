package com.ownattitude.shop.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

@ConfigurationProperties(prefix = "app.storage.s3")
public record S3StorageProperties(
        String bucket,
        String region,
        URI endpoint,
        String accessKey,
        String secretKey,
        boolean pathStyleAccess
) {
}
