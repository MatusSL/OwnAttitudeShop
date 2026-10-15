package com.ownattitude.shop.service.payment;

import com.stripe.StripeClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class StripePaymentService implements IPaymentService {
    private final StripeClient client = StripeClient.builder()
            .setApiKey("PLACEHOLDER_API_KEY")
            .setMaxNetworkRetries(3)
            .build();


    @Override
    public boolean startCheckout() {
        log.info("Payment process started");
        return false;
    }

}
