package com.ownattitude.shop.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.stream.Stream;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("e2e")
@SpringBootTest(properties = "management.health.redis.enabled=false")
@AutoConfigureMockMvc
class ActuatorTest {
    @Autowired
    MockMvc mvc;

    static Stream<Arguments> nonHealthEndpoints() {
        return Stream.of(
            Arguments.of("env"),
            Arguments.of("beans"),
            Arguments.of("heapdump"),
            Arguments.of("configprops"),
            Arguments.of("mappings"),
            Arguments.of("loggers"),
            Arguments.of("threaddump"),
            Arguments.of("metrics"),
            Arguments.of("shutdown")
        );
    }

    @Test
    void anonymousHealthReturnsOnlyStatus() throws Exception {
        mvc.perform(get("/actuator/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.components").doesNotExist())
            .andExpect(jsonPath("$.details").doesNotExist());
    }

    @ParameterizedTest
    @MethodSource(value = "nonHealthEndpoints")
    void anonymousCannotReachOtherEndpoints(String id) throws Exception {
        String endpoint = "/actuator/" + id;

        mvc.perform(get(endpoint))
            .andExpect(status().is4xxClientError());
    }

    @ParameterizedTest
    @MethodSource(value = "nonHealthEndpoints")
    void nonHealthEndpointsAreNotExposedEvenWhenAuthenticated(String id) throws Exception {
        mvc.perform(get("/actuator/" + id).with(
                user("admin@test.com").authorities(new SimpleGrantedAuthority("ADMIN"))))
            .andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @ValueSource(strings = {"liveness", "readiness"})
    void probesAreReachableAnonymously(String probe) throws Exception {
        mvc.perform(get("/actuator/health/" + probe))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void unknownPathReturns404Not500() throws Exception {
        mvc.perform(get("/api/v1/does-not-exist").with(
                user("user@test.com")))
            .andExpect(status().isNotFound());
    }
}