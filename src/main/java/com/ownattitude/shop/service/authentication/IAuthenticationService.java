package com.ownattitude.shop.service.authentication;

import com.ownattitude.shop.request.LoginRequest;
import com.ownattitude.shop.request.SignUpRequest;

public interface IAuthenticationService {
    String login(LoginRequest loginRequest);

    String signUp(SignUpRequest signUpRequest);
}
