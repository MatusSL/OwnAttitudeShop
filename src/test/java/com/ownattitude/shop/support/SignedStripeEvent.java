package com.ownattitude.shop.support;

import com.google.gson.JsonObject;
import com.stripe.Stripe;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;

/** Synthetic snapshot events based on Stripe's Event and Checkout Session contracts.
 * No Stripe calls or real signing secrets. Signatures use the actual timestamp.payload HMAC format.
 */
public final class SignedStripeEvent {
    public static final String SECRET = "whsec_local_webhook_regression_tests_only";
    private SignedStripeEvent() {}

    public static JsonObject checkout(String eventId, String type, String orderId, long cents, String status) {
        JsonObject session = new JsonObject();
        session.addProperty("id", "cs_test_webhook");
        session.addProperty("object", "checkout.session");
        session.addProperty("client_reference_id", orderId);
        session.addProperty("payment_status", status);
        session.addProperty("status", "complete");
        session.addProperty("amount_total", cents);
        session.addProperty("currency", "eur");
        JsonObject data = new JsonObject();
        data.add("object", session);
        JsonObject event = new JsonObject();
        event.addProperty("id", eventId);
        event.addProperty("object", "event");
        event.addProperty("api_version", Stripe.API_VERSION);
        event.addProperty("created", Instant.now().getEpochSecond());
        event.addProperty("livemode", false);
        event.addProperty("type", type);
        event.add("data", data);
        return event;
    }

    public static String signature(String body) {
        return signature(body, SECRET, Instant.now().getEpochSecond());
    }

    public static String signature(String body, String secret, long timestamp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String hash = HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
            return "t=" + timestamp + ",v1=" + hash;
        } catch (java.security.GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot sign test payload", failure);
        }
    }
}
