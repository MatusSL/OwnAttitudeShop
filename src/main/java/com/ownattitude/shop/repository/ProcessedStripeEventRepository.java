package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.ProcessedStripeEvent;
import jakarta.transaction.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedStripeEventRepository extends JpaRepository<ProcessedStripeEvent, String> {
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO processed_stripe_events (event_id)
        VALUES (:eventId)
        ON CONFLICT (event_id) DO NOTHING
        """, nativeQuery = true)
    int claim(@Param("eventId") String eventId);

    void deleteByEventId(String eventId);
}
