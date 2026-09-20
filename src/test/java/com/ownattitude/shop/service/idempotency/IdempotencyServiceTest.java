package com.ownattitude.shop.service.idempotency;


import com.ownattitude.shop.repository.IdempotencyRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class IdempotencyServiceTest {

    @Mock
    private IdempotencyRecordRepository repository;

    private IdempotencyService service;

    @BeforeEach
    void setUp() {
        service = new IdempotencyService(repository);
    }


    @Test
    void returnsTrueWhenRepositoryClaimsKey() {
        UUID key = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        when(repository.claim(userId, key)).thenReturn(1);

        boolean result = service.claimIdempotencyKey(key, userId);

        assertThat(result).isTrue();

        verify(repository).claim(userId, key);
    }

    @Test
    void returnsFalseWhenKeyWasAlreadyClaimed() {
        UUID key = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        when(repository.claim(userId, key)).thenReturn(0);

        boolean result = service.claimIdempotencyKey(key, userId);

        assertThat(result).isFalse();

        verify(repository).claim(userId, key);
    }

    @Test
    void propagatesUnexpectedRepositoryFailure() {
        UUID key = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        RuntimeException exception = new RuntimeException("Database unavailable");

        when(repository.claim(userId, key)).thenThrow(exception);

        assertThatThrownBy(() ->
                service.claimIdempotencyKey(key, userId)
        ).isSameAs(exception);
    }
}
