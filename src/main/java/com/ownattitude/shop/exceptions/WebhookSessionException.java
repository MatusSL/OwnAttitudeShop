package com.ownattitude.shop.exceptions;

import lombok.Getter;

@Getter
public class WebhookSessionException extends IllegalStateException {
    private final String eventId;
    private final String eventType;
    private final String apiVersion;
    private final String actualObjectType;

    public WebhookSessionException(String message, String eventId, String eventType, String apiVersion,
                                   String actualObjectType) {
        super(message);
        this.eventId = eventId;
        this.eventType = eventType;
        this.apiVersion = apiVersion;
        this.actualObjectType = actualObjectType;
    }
}
