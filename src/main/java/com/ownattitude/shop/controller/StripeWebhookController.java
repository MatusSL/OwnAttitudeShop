package com.ownattitude.shop.controller;

import com.ownattitude.shop.service.webhook.IWebhookService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("${api.prefix}/webhooks/stripe")
@RequiredArgsConstructor
public class StripeWebhookController {
    private final IWebhookService webhookService;

    @PostMapping
    public ResponseEntity<Void> handleWebhook(
        @RequestBody String payload,
        @RequestHeader("Stripe-Signature") String signature
    ) {
        webhookService.handleWebhook(payload, signature);
        return ResponseEntity.ok().build();
    }

}