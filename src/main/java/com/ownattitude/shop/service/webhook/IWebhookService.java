package com.ownattitude.shop.service.webhook;

public interface IWebhookService {
    void handleWebhook(String payload, String signature);
}
