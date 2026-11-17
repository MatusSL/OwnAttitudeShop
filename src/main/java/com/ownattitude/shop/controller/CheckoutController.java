package com.ownattitude.shop.controller;

import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.request.GuestCheckoutRequest;
import com.ownattitude.shop.response.ApiResponse;
import com.ownattitude.shop.service.order.GuestOrderService;
import com.ownattitude.shop.service.payment.IPaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;


@RestController
@RequiredArgsConstructor
@RequestMapping("${api.prefix}/checkout")
public class CheckoutController {
    private final IPaymentService paymentService;
    private final GuestOrderService guestOrderService;

    @PostMapping("/guest")
    public ResponseEntity<ApiResponse> guestCheckout(
        @Valid @RequestBody GuestCheckoutRequest request,
        @RequestHeader("Idempotency-Key") UUID idempotencyKey
    ) {
        Order order = guestOrderService.findOrCreate(request, idempotencyKey);
        String url = paymentService.ensureCheckoutSession(order).getUrl();
        return ResponseEntity.ok(new ApiResponse(url, "checkout session created"));
    }

    @PostMapping
    public ResponseEntity<ApiResponse> checkout(
        @AuthenticationPrincipal User user,
        @RequestHeader("Idempotency-Key") UUID idempotencyKey
    ) {
        String url = paymentService.startCheckout(user.getId(), idempotencyKey);
        ApiResponse response = new ApiResponse(url, "checkout session created");
        return ResponseEntity.ok(response);
    }
}
