package com.ownattitude.shop.service.idempotency;

import com.ownattitude.shop.repository.IdempotencyRecordRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class IdempotencyService implements IIdempotencyService {
    private final IdempotencyRecordRepository idempotencyRecordRepository;

    @Override
    public boolean claimIdempotencyKey(UUID key, UUID userId) {
        boolean claimed = idempotencyRecordRepository.claim(userId, key) == 1;

        if (!claimed) {
            log.info(
                    "Duplicate request detected: idempotency key already claimed, userId={}, key={}",
                    userId,
                    key
            );
            return false;
        }

        log.debug(
                "Idempotency key claimed: userId={}, key={}",
                userId,
                key
        );
        return true;
    }
}
