package com.ownattitude.shop.controller;

import com.ownattitude.shop.request.LoginRequest;
import com.ownattitude.shop.request.SignUpRequest;
import com.ownattitude.shop.response.ApiResponse;
import com.ownattitude.shop.service.authentication.AuthenticationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequiredArgsConstructor
@RestController
@RequestMapping("${api.prefix}/auth")
public class AuthenticationController {
    private final AuthenticationService authService;

    @PostMapping("/login")
    public ResponseEntity<ApiResponse> login(@Valid @RequestBody LoginRequest loginRequest) {
        String token = authService.login(loginRequest);
        return ResponseEntity.ok(new ApiResponse(HttpStatus.OK, token, "Login successful"));
    }

    @PostMapping("/sign-up")
    public ResponseEntity<ApiResponse> signUp(@Valid @RequestBody SignUpRequest signUpRequest) {
        String token = authService.signUp(signUpRequest);
        return ResponseEntity.ok(new ApiResponse(HttpStatus.OK, token, "Sign up successful"));
    }
}
