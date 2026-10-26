package com.ownattitude.shop.repository;

import com.ownattitude.shop.service.stripeevent.StripeEventService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"})
@Import(StripeEventService.class)
@Testcontainers(disabledWithoutDocker = true)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ProcessedStripeEventRepositoryTest {
    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @Autowired private ProcessedStripeEventRepository repository;
    @Autowired private StripeEventService service;
    @Autowired private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        repository.deleteAll();
    }

    @Test
    void firstClaimNeedsNoUserAndStoresTimestamp() {
        assertThat(repository.claim("evt_test_first")).isEqualTo(1);
        var saved = repository.findById("evt_test_first").orElseThrow();
        assertThat(saved.getEventId()).isEqualTo("evt_test_first");
        assertThat(saved.getProcessedAt()).isNotNull();
    }

    @Test
    void duplicateIdIsGloballyRejected() {
        assertThat(repository.claim("evt_test_duplicate")).isEqualTo(1);
        assertThat(repository.claim("evt_test_duplicate")).isZero();
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void differentEventsCanBothBeClaimed() {
        assertThat(repository.claim("evt_test_one")).isEqualTo(1);
        assertThat(repository.claim("evt_test_two")).isEqualTo(1);
        assertThat(repository.count()).isEqualTo(2);
    }

    @Test
    void eventServiceRequiresOuterTransaction() {
        assertThatThrownBy(() -> service.claimEvent("evt_test_no_transaction"))
            .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(repository.count()).isZero();
    }

    @Test
    void committedClaimPreventsRepeatProcessing() {
        var tx = new TransactionTemplate(transactionManager);
        assertThat(tx.<Boolean>execute(status -> service.claimEvent("evt_test_commit"))).isTrue();
        assertThat(tx.<Boolean>execute(status -> service.claimEvent("evt_test_commit"))).isFalse();
    }

    @Test
    void failedBusinessTransactionRollsBackClaimAndAllowsRetry() {
        var tx = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> tx.execute(status -> {
            assertThat(service.claimEvent("evt_test_retry")).isTrue();
            throw new IllegalStateException("Order update failed");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(repository.existsById("evt_test_retry")).isFalse();
        assertThat(tx.<Boolean>execute(status -> service.claimEvent("evt_test_retry"))).isTrue();
    }

    @Test
    void simultaneousClaimsHaveExactlyOneWinner() throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        Callable<Boolean> claim = () -> {
            ready.countDown();
            if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
            return new TransactionTemplate(transactionManager).execute(status -> service.claimEvent("evt_test_race"));
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            try {
                var first = pool.submit(claim);
                var second = pool.submit(claim);
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
                assertThat(repository.count()).isEqualTo(1);
            } finally {
                start.countDown();
                pool.shutdownNow();
            }
        }
    }
}
