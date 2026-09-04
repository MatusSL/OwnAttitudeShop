package com.ownattitude.shop.config;

import lombok.RequiredArgsConstructor;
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

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/api/v1/products/**")
                    .permitAll()

                .requestMatchers(HttpMethod.POST, "/api/v1/auth/**")
                        .permitAll()

                .requestMatchers(HttpMethod.GET, "/api/v1/demo/**")
                        .permitAll()

                .requestMatchers(HttpMethod.POST, "/api/v1/products/**")
                    .hasAuthority("ADMIN")

                .requestMatchers(HttpMethod.PATCH, "/api/v1/products/**")
                    .hasAuthority("ADMIN")

                .requestMatchers(HttpMethod.DELETE, "/api/v1/products/**")
                    .hasAuthority("ADMIN")

                .anyRequest().authenticated()
        )
                .sessionManagement(sessionManagement ->
                    sessionManagement.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )
                .authenticationProvider(authProvider)
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
