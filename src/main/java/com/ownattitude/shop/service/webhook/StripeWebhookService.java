package com.ownattitude.shop.service.webhook;

import com.google.gson.JsonParseException;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.service.order.OrderService;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.model.checkout.Session;
import com.stripe.net.Webhook;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class StripeWebhookService implements IWebhookService {
    private final OrderService orderService;

    @Value("${stripe.webhook-secret}")
    private String stripeSecret;

    @Override
    public void handleWebhook(String payload, String signature) {
        log.info("handleWebhook started");

        Event event = constructEvent(payload, signature);

        if (!isPaymentExpiredEventType(event) && !isPaymentSucceededEventType(event)) {
            log.debug(
                "Ignoring Stripe event: eventId={} type={}",
                event.getId(), event.getType()
            );
            return;
        }

        Session session = extractSession(event);

        StripeWebhookData data = getStripeWebhookData(event, session);
        log.info("StripeWebhookData extracted from event and session");


        String clientRefId = data.getClientReferenceId();

        if (isPaymentExpiredEventType(event)) {
            log.info("Applying unsuccessful checkout to order={}", clientRefId);
            orderService.applyUnsuccessfulCheckout(data);

            log.debug("Successfully applied unsuccessful checkout to order={}", clientRefId);
            return;
        }

        if (!session.getPaymentStatus().equals("paid")) {
            log.debug("Session payment status does not equal 'paid'");
            return;
        }

        log.info("Applying successful checkout to order={}", clientRefId);

        orderService.applyPaidCheckout(data);
        log.debug("Successfully applied successful checkout to order={}", clientRefId);
    }

    private static boolean isPaymentExpiredEventType(Event event) {
        String eventType = event.getType();
        return eventType.equals("checkout.session.expired");
    }

    private static boolean isPaymentSucceededEventType(Event event) {
        List<String> paymentSucceededTypes = List.of(
            "checkout.session.completed",
            "checkout.session.async_payment_succeeded"
        );

        String eventType = event.getType();

        return paymentSucceededTypes.contains(eventType);
    }

    private StripeWebhookData getStripeWebhookData(Event event, Session session) {
        BigDecimal amount = BigDecimal.valueOf(session.getAmountTotal()).movePointLeft(2);
        return StripeWebhookData.builder()
            .eventId(event.getId())
            .sessionId(session.getId())
            .clientReferenceId(session.getClientReferenceId())
            .amount(amount)
            .currency(session.getCurrency())
            .build();
    }

    private Event constructEvent(String payload, String signature) throws ResponseStatusException {
        try {
            Event event = Webhook.constructEvent(payload, signature, stripeSecret);

            log.info("StripeEvent constructed successfully");
            return event;

        } catch (SignatureVerificationException | JsonParseException e) {
            log.error("Failed to construct event from stripe payload={}", payload);

            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Invalid Stripe webhook", e
            );
        }
    }

    private Session extractSession(Event event) throws IllegalStateException {
        var object = event.getDataObjectDeserializer()
            .getObject()
            .orElseThrow(() -> {
                log.error("Failed to get StripeObject from DeserializerEvent={}", event);

                return new IllegalStateException(
                    "Cannot deserialize Stripe event " + event.getId()
                );
            });

        if (object instanceof Session session) {
            log.info("Successfully extracted Session from StripEvent");
            return session;
        }

        log.error("Failed to get Session from StripeObject={}", object);
        throw new IllegalStateException(
            "Expected Checkout Session for event " + event.getId()
        );
    }
}
