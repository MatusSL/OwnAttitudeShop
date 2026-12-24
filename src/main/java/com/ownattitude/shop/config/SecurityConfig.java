package com.ownattitude.shop.config;

import com.ownattitude.shop.filter.AuthRateLimitFilter;
import com.ownattitude.shop.filter.JwtAuthentificationFilter;
import com.ownattitude.shop.security.AuthEntryPoint;
import com.ownattitude.shop.security.JsonAccessDeniedHandler;
import com.ownattitude.shop.service.ratelimit.IRateLimitService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {
    private final JwtAuthentificationFilter jwtAuthFilter;
    private final AuthenticationProvider authProvider;
    private final IRateLimitService rateLimitService;
    private final AuthEntryPoint authEntryPoint;
    private final JsonAccessDeniedHandler accessDeniedHandler;

    @Value("${api.prefix}")
    private String apiPrefix;


    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) {
        var rateLimitFilter =
            new AuthRateLimitFilter(rateLimitService, apiPrefix);

        String catalogPaths = apiPrefix + "/products/**";

        return http
            .csrf(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth

                .requestMatchers(HttpMethod.GET, "/", "/index.html", "/styles.css", "/app.js",
                    "/checkout/success", "/checkout/cancel")
                .permitAll()

                // ----- /products/ -----
                .requestMatchers(HttpMethod.GET, catalogPaths)
                .permitAll()

                .requestMatchers(HttpMethod.POST, catalogPaths)
                .hasAuthority("ADMIN")

                .requestMatchers(HttpMethod.PUT, catalogPaths)
                .hasAuthority("ADMIN")

                .requestMatchers(HttpMethod.PATCH, catalogPaths)
                .hasAuthority("ADMIN")

                .requestMatchers(HttpMethod.DELETE, catalogPaths)
                .hasAuthority("ADMIN")

                // ----- /auth/ -----
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/**")
                .permitAll()

                // ----- /webhooks/ -----
                .requestMatchers(HttpMethod.POST, apiPrefix + "/checkout/guest")
                .permitAll()

                .requestMatchers(HttpMethod.POST, "/api/v1/webhooks/stripe")
                .permitAll()

                .requestMatchers(EndpointRequest.to(HealthEndpoint.class)).permitAll()
                .requestMatchers(EndpointRequest.toAnyEndpoint()).denyAll()

                .anyRequest().authenticated()
            )
            .sessionManagement(session ->
                session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            )
            .exceptionHandling(e -> e
                .authenticationEntryPoint(authEntryPoint)
                .accessDeniedHandler(accessDeniedHandler)
            )
            .authenticationProvider(authProvider)

            // ----- FILTERS -----
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(rateLimitFilter, JwtAuthentificationFilter.class)

            .build();
    }
}
