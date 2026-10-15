package com.ownattitude.shop.config;

import com.stripe.StripeClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class StripeConfig {
    
    @Bean
    StripeClient stripeClient(@Value("{stripe.api-key}") String apiKey) {
        return StripeClient.builder()
                .setApiKey(apiKey)
                .setMaxNetworkRetries(3)
                .build();
    }
}
