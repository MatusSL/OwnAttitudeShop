package com.ownattitude.shop.model;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class StripeWebhookData {
    private String eventId;
    private String sessionId;
    private String clientReferenceId;
    private String buyerName;
    private String buyerEmail;
    private String buyerPhone;
    private String shippingRecipientName;
    private String shippingAddressLine1;
    private String shippingAddressLine2;
    private String shippingCity;
    private String shippingState;
    private String shippingPostalCode;
    private String shippingCountry;
    private BigDecimal amount;
    private String currency;
}
