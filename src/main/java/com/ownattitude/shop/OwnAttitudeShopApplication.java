package com.ownattitude.shop;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class OwnAttitudeShopApplication {
    public static void main(String[] args) {
        SpringApplication.run(OwnAttitudeShopApplication.class, args);
    }

}
