package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.enums.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
public class IdempotencyRecordRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private IdempotencyRecordRepository idempotencyRepository;

    @Autowired
    private UserRepository userRepository;

    @AfterEach
    void cleanDatabase() {
        idempotencyRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void insertsFirstClaim() {
        User user = createUser();
        UUID key = UUID.randomUUID();

        int insertedRows = idempotencyRepository.claim(user.getId(), key);

        assertThat(insertedRows).isEqualTo(1);
        assertThat(idempotencyRepository.count()).isEqualTo(1);
    }

    private User createUser() {
        User user = User.builder()
            .displayName("Repository Test User")
            .email(UUID.randomUUID() + "@example.com")
            .passwordHash("test-password")
            .role(Role.USER)
            .build();

        return userRepository.saveAndFlush(user);
    }

    @Test
    void repeatedClaimsRejected() {
        User user = createUser();

        UUID userId = user.getId();
        UUID key = UUID.randomUUID();

        int firstClaim = idempotencyRepository.claim(userId, key);
        int secondClaim = idempotencyRepository.claim(userId, key);

        assertThat(firstClaim).isEqualTo(1);
        assertThat(secondClaim).isEqualTo(0);
        assertThat(idempotencyRepository.count()).isEqualTo(1);
    }

    @Test
    void sameKeyForDifferentUserSucceeds() {
        User firstUser = createUser();
        User secondUser = createUser();
        UUID key = UUID.randomUUID();

        int firstUserClaim = idempotencyRepository.claim(firstUser.getId(), key);
        int secondUserClaim = idempotencyRepository.claim(secondUser.getId(), key);

        assertThat(firstUserClaim).isEqualTo(1);
        assertThat(secondUserClaim).isEqualTo(1);
        assertThat(idempotencyRepository.count()).isEqualTo(2);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void twoConcurrentClaimsHaveOneWinner() throws Exception {
        User user = createUser();
        UUID userId = user.getId();
        UUID key = UUID.randomUUID();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {

            try {
                Future<Integer> firstClaim = executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return idempotencyRepository.claim(userId, key);
                });

                Future<Integer> secondClaim = executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return idempotencyRepository.claim(userId, key);
                });

                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();

                start.countDown();

                int firstResult = firstClaim.get(5, TimeUnit.SECONDS);
                int secondResult = secondClaim.get(5, TimeUnit.SECONDS);

                assertThat(List.of(firstResult, secondResult))
                        .containsExactlyInAnyOrder(1, 0);

                assertThat(idempotencyRepository.count()).isEqualTo(1);
            } finally {
                start.countDown();
                executor.shutdownNow();
            }
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void throwsExceptionForInvalidUserForeignKey() {
        UUID userId = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        assertThatThrownBy(() ->
                idempotencyRepository.claim(userId, key)
        ).isInstanceOf(DataIntegrityViolationException.class);
    }
}
