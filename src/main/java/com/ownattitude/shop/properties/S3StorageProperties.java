package com.ownattitude.shop.properties;

import lombok.AllArgsConstructor;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

@Data
@AllArgsConstructor
@ConfigurationProperties(prefix = "app.storage.s3")
public class S3StorageProperties {
    String bucket;
    String region;
    URI endpoint;
    String accessKey;
    String secretKey;
    Boolean pathStyleAccess;
}