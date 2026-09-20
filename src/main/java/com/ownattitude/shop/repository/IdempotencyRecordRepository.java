package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.IdempotencyRecord;
import jakarta.transaction.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, UUID> {
    @Modifying
    @Transactional
    @Query(value = """
            INSERT INTO processed_requests (user_id, idempotency_key)
            VALUES (:userId, :idempotencyKey)
            ON CONFLICT (user_id, idempotency_key) DO NOTHING
            """, nativeQuery = true)
    int claim(
            @Param("userId") UUID userId,
            @Param("idempotencyKey") UUID idempotencyKey
    );
}
