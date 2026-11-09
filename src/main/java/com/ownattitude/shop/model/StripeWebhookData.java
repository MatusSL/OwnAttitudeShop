package com.ownattitude.shop.model;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class StripeWebhookData {
    String eventId;
    String sessionId;
    String clientReferenceId;
    BigDecimal amount;
    String currency;
}
