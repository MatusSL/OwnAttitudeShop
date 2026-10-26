package com.ownattitude.shop.service.stripeevent;

public interface IStripeEventService {
    boolean claimEvent(String eventId);

    void deleteEventByEventId(String eventId);
}
