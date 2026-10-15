package com.ownattitude.shop.service.payment;

import com.stripe.StripeClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class StripePaymentService implements IPaymentService {
    private final StripeClient stripeClient;


    @Override
    public String startCheckout() {
        log.info("Payment process started");
        return "";
    }

}
