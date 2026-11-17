package com.ownattitude.shop.exceptions;

import com.ownattitude.shop.enums.WebhookStage;
import lombok.Getter;

import java.util.UUID;

@Getter
public class WebhookException extends RuntimeException {
    private final UUID orderId;
    private final WebhookStage stage;
    private final String eventId;
    private final String paymentSessionId;

    public WebhookException(String message, WebhookStage stage, UUID orderId,
                            String eventId, String paymentSessionId, Throwable cause) {
        super(message, cause);
        this.stage = stage;
        this.orderId = orderId;
        this.eventId = eventId;
        this.paymentSessionId = paymentSessionId;
    }
}
