package com.ownattitude.shop.service.webhook;

import com.google.gson.JsonParseException;
import com.ownattitude.shop.enums.CheckoutOutcome;
import com.ownattitude.shop.model.StripeWebhookData;
import com.ownattitude.shop.service.order.OrderService;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.model.StripeObject;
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

        if (isUnexpectedEventType(event)) {
            log.debug(
                "Ignoring Stripe event: eventId={} type={}",
                event.getId(), event.getType()
            );
            return;
        }

        Session session = extractSession(event);

        StripeWebhookData data = getStripeWebhookData(event, session);
        log.info("StripeWebhookData extracted from event and session");

        if (isPaymentUnsuccessfulEventType(event)) {
            orderService.applyCheckout(data, CheckoutOutcome.UNSUCCESSFUL);
            return;
        }

        if (!session.getPaymentStatus().equals("paid")) {
            log.debug(
                "Discarding webhook, payment status != paid, eventId={}, paymentStatus={}",
                data.getEventId(), session.getPaymentStatus()
            );
            return;
        }

        orderService.applyCheckout(data, CheckoutOutcome.PAID);
    }

    private static boolean isUnexpectedEventType(Event event) {
        return !isPaymentUnsuccessfulEventType(event) && !isPaymentSucceededEventType(event);
    }

    private static boolean isPaymentUnsuccessfulEventType(Event event) {
        List<String> unsuccessfulEventTypes = List.of(
            "checkout.session.expired",
            "checkout.session.async_payment_failed"
        );

        String eventType = event.getType();
        return unsuccessfulEventTypes.contains(eventType);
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
        var builder = StripeWebhookData.builder()
            .eventId(event.getId())
            .sessionId(session.getId())
            .clientReferenceId(session.getClientReferenceId())
            .amount(BigDecimal.valueOf(session.getAmountTotal()).movePointLeft(2))
            .currency(session.getCurrency());

        var customer = session.getCustomerDetails();
        if (customer != null) {
            builder.buyerName(customer.getName())
                .buyerEmail(customer.getEmail())
                .buyerPhone(customer.getPhone());
        }

        var information = session.getCollectedInformation();
        if (information == null || information.getShippingDetails() == null) {
            return builder.build();
        }

        var shipping = information.getShippingDetails();
        builder.shippingRecipientName(shipping.getName());

        var address = shipping.getAddress();
        if (address == null) {
            return builder.build();
        }

        return builder.shippingAddressLine1(address.getLine1())
            .shippingAddressLine2(address.getLine2())
            .shippingCity(address.getCity())
            .shippingState(address.getState())
            .shippingCountry(address.getCountry())
            .shippingPostalCode(address.getPostalCode())
            .build();
    }

    private Event constructEvent(String payload, String signature) throws ResponseStatusException {
        try {
            Event event = Webhook.constructEvent(payload, signature, stripeSecret);

            log.info("StripeEvent constructed successfully");
            return event;

        } catch (SignatureVerificationException | JsonParseException e) {
            log.error(
                "Stripe webhook rejected: reason={}",
                e.getClass().getSimpleName()
            );

            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Invalid Stripe webhook", e
            );
        }
    }

    private Session extractSession(Event event) throws IllegalStateException {
        StripeObject object = event.getDataObjectDeserializer()
            .getObject()
            .orElseThrow(() -> {

                log.error(
                    "Cannot deserialize Stripe event: eventId={} type={} apiVersion={}",
                    event.getId(),
                    event.getType(),
                    event.getApiVersion()
                );

                return new IllegalStateException(
                    "Cannot deserialize Stripe event " + event.getId()
                );
            });

        if (object instanceof Session session) {
            log.info("Successfully extracted Session from StripEvent");
            return session;
        }

        log.error(
            "Expected Checkout Session: eventId={} type={} actualClass={}",
            event.getId(),
            event.getType(),
            object.getClass().getSimpleName()
        );

        throw new IllegalStateException(
            "Expected Checkout Session for event " + event.getId()
        );
    }
}
