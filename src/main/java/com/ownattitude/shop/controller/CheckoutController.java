package com.ownattitude.shop.controller;

import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.response.ApiResponse;
import com.ownattitude.shop.service.payment.IPaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


@RestController
@RequiredArgsConstructor
@RequestMapping("${api.prefix}/checkout")
public class CheckoutController {
    private final IPaymentService paymentService;

    @PostMapping("/")
    public ResponseEntity<ApiResponse> checkout(@AuthenticationPrincipal User user) {
        String url = paymentService.startCheckout(user.getId());
        ApiResponse response = new ApiResponse(HttpStatus.OK, url, "checkout successful");
        return ResponseEntity.ok(response);
    }
}
