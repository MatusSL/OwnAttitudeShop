package com.ownattitude.shop.service.authentication;

import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.enums.Role;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.repository.UserRepository;
import com.ownattitude.shop.request.LoginRequest;
import com.ownattitude.shop.request.SignUpRequest;
import com.ownattitude.shop.service.jwt.JwtService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthenticationService implements IAuthenticationService {
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authManager;

    @Override
    public String login(LoginRequest loginRequest) throws AuthenticationException {
        log.info("Starting login attempt for user");

        Authentication authentication = authManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        loginRequest.getEmail(),
                        loginRequest.getPassword()
                )
        );

        User user = (User) authentication.getPrincipal();

        if (user == null) {
            log.atError()
                    .addKeyValue("email", loginRequest.getEmail())
                    .log("Failed to get valid principal for user");

            throw new RuntimeException("Invalid email or password");
        }

        log.info("User {} successfully logged in", user.getId());
        return jwtService.generateToken(user);
    }

    @Override
    public String signUp(SignUpRequest signUpRequest) throws ResourceNotFoundException {
        log.info("Starting sign up attempt for user");

        User user = new User();
        user.setDisplayName(signUpRequest.getName());
        user.setPasswordHash(passwordEncoder.encode(signUpRequest.getPassword()));
        user.setEmail(signUpRequest.getEmail());
        user.setRole(Role.USER);
        userRepository.save(user);

        log.info("User {} signed up, generating JWT token", user.getId());
        return jwtService.generateToken(user);
    }
}
