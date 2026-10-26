package com.ownattitude.shop.service.idempotency;

import java.util.UUID;

public interface IIdempotencyService {
    boolean claimIdempotencyKey(UUID userId, UUID key);
}
