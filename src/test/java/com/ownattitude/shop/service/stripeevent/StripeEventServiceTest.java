package com.ownattitude.shop.service.stripeevent;

import com.ownattitude.shop.repository.ProcessedStripeEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripeEventServiceTest {
    @Mock private ProcessedStripeEventRepository repository;
    private StripeEventService service;

    @BeforeEach
    void setUp() {
        service = new StripeEventService(repository);
    }

    @Test
    void claimsStripeStringIdWithoutUuidParsingOrUser() {
        when(repository.claim("evt_test_123")).thenReturn(1);
        assertThat(service.claimEvent("evt_test_123")).isTrue();
        verify(repository).claim("evt_test_123");
    }

    @Test
    void duplicateReturnsFalse() {
        when(repository.claim("evt_test_duplicate")).thenReturn(0);
        assertThat(service.claimEvent("evt_test_duplicate")).isFalse();
    }

    @Test
    void databaseFailurePropagatesForTransactionRollback() {
        var failure = new IllegalStateException("Database unavailable");
        when(repository.claim("evt_test_failure")).thenThrow(failure);
        assertThatThrownBy(() -> service.claimEvent("evt_test_failure")).isSameAs(failure);
    }
}
