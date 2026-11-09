package com.ownattitude.shop.service.stripeevent;

import com.ownattitude.shop.repository.ProcessedStripeEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class StripeEventService implements IStripeEventService {
    private final ProcessedStripeEventRepository processedStripeEventRepository;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claimEvent(String eventId) {
        boolean claimed = processedStripeEventRepository.claim(eventId) == 1;

        if (!claimed) {
            log.info(
                "Stripe event already processed, eventId={}",
                eventId
            );
            return false;
        }

        log.debug(
            "Stripe event claimed, eventId={}",
            eventId
        );
        return true;
    }

    @Override
    public void deleteEventByEventId(String eventId) {
        processedStripeEventRepository.deleteByEventId(eventId);
    }


}
