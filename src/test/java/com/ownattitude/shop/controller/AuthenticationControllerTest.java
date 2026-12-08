package com.ownattitude.shop.controller;

import com.ownattitude.shop.service.authentication.AuthenticationService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthenticationControllerTest {
    private final AuthenticationService auth = mock(AuthenticationService.class);
    private final ApiExceptionHandler exceptionHandler =
        new ApiExceptionHandler(Optional.empty());

    private final MockMvc mvc = MockMvcBuilders
        .standaloneSetup(new AuthenticationController(auth))
        .addPlaceholderValue("api.prefix", "/api/v1")
        .setControllerAdvice(exceptionHandler)
        .build();

    private static final String ENDPOINT = "/api/v1/auth/sign-up";

    @Test
    void blankNameGets400() throws Exception {
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                    "name": "",
                    "email": "user@test.com",
                    "password": "abcdeABCDE12"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void nullNameGets400() throws Exception {
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                    "name": null,
                    "email": "user@test.com",
                    "password": "abcdeABCDE12"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void blankEmailGets400() throws Exception {
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                    "name": "test",
                    "email": "",
                    "password": "abcdeABCDE12"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void nullEmailGets400() throws Exception {
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                    "name": "test",
                    "email": null,
                    "password": "abcdeABCDE12"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void nonEmailGets400() throws Exception {
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                    "name": "test",
                    "email": "usertest.com",
                    "password": "abcdeABCDE12"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void tooShortPasswordGet400() throws Exception {
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                    "name": "test",
                    "email": "user@test.com",
                    "password": "abcdABCD12"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void overlongPasswordGets400() throws Exception {
        String password = "aA1".repeat(24) + "a";
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "name": "test",
                        "email": "test@email.com",
                        "password": "%s"
                    }
                    """.formatted(password)))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void nonUpperCasePasswordGets400() throws Exception {
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "name": "test",
                        "email": "test@email.com",
                        "password": "abcdeabcde12"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void nonLowerCasePasswordGets400() throws Exception {
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "name": "test",
                        "email": "test@email.com",
                        "password": "ABCDEABCDE12"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void noNumberCasePasswordGets400() throws Exception {
        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "name": "test",
                        "email": "test@email.com",
                        "password": "abcdefABCDEF"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(auth);
    }

    @Test
    void shortPasswordIsNotRejectedByLogin() throws Exception {
        when(auth.login(any())).thenReturn("TEST-TOKEN");

        mvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "email": "user@test.com",
                        "password": "short123"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").value("TEST-TOKEN"))
            .andExpect(jsonPath("$.message").value("Login successful"));
    }

    @Test
    void validBodyGets200() throws Exception {
        when(auth.signUp(any())).thenReturn("TEST-TOKEN");

        mvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "name": "test",
                        "email": "user@test.com",
                        "password": "abcdeABCDE123"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data").value("TEST-TOKEN"))
            .andExpect(jsonPath("$.message").value("Sign up successful"));
    }
}
