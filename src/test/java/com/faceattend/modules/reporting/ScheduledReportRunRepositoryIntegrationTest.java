package com.faceattend.modules.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class ScheduledReportRunRepositoryIntegrationTest {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_report_run_test")
          .withUsername("faceattend_test")
          .withPassword("test-only-password");

  @DynamicPropertySource
  static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private JdbcTemplate jdbc;
  @Autowired private ScheduledReportRunRepository repository;
  @Autowired private PlatformTransactionManager transactionManager;

  private UUID actorId;

  @BeforeEach
  void setUp() {
    actorId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO user_account (
          id, username, username_normalized, password_hash, status, failed_login_attempts
        ) VALUES (?, ?, ?, 'test-only-password-hash', 'ACTIVE', 0)
        """,
        actorId,
        "scheduled-run-" + actorId,
        "scheduled-run-" + actorId);
  }

  @Test
  void claimsDueRunRecoversExpiredLeaseAndFencesStaleWorker() {
    UUID runId = createDueRun();

    var firstClaim = repository.claimDue(10);
    assertThat(firstClaim).hasSize(1);
    assertThat(firstClaim.getFirst().id()).isEqualTo(runId);
    assertThat(firstClaim.getFirst().attemptCount()).isEqualTo(1);
    assertThat(repository.ownsActiveLease(runId, 1)).isTrue();
    assertThat(repository.claimDue(10)).isEmpty();

    jdbc.update(
        """
        UPDATE attendance_report_run
        SET lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second'
        WHERE id = ?
        """,
        runId);
    var recovered = repository.claimDue(10);

    assertThat(recovered).hasSize(1);
    assertThat(recovered.getFirst().attemptCount()).isEqualTo(2);
    assertThat(repository.markSent(runId, 1)).isFalse();
    assertThat(repository.ownsActiveLease(runId, 2)).isTrue();
    assertThat(repository.markSent(runId, 2)).isTrue();
    assertThat(status(runId)).isEqualTo("SENT");
  }

  @Test
  void retriesTransientFailureWithBackoffAndHonorsAttemptLimit() {
    UUID runId = createDueRun();
    var claim = repository.claimDue(10).getFirst();

    assertThat(repository.markFailure(runId, claim.attemptCount(), "SMTP_DELIVERY_FAILED", false))
        .isTrue();
    assertThat(status(runId)).isEqualTo("RETRY");
    assertThat(
            jdbc.queryForObject(
                "SELECT next_attempt_at > CURRENT_TIMESTAMP FROM attendance_report_run WHERE id = ?",
                Boolean.class,
                runId))
        .isTrue();

    jdbc.update(
        """
        UPDATE attendance_report_run
        SET status = 'PROCESSING',
            attempt_count = 5,
            lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second',
            started_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        runId);
    assertThat(repository.claimDue(10)).isEmpty();
    assertThat(status(runId)).isEqualTo("FAILED");
    assertThat(failureCode(runId)).isEqualTo("RETRY_LIMIT_EXCEEDED");
  }

  @Test
  void permanentlyFailsAClaimedRunWithoutSchedulingAnotherAttempt() {
    UUID runId = createDueRun();
    var claim = repository.claimDue(10).getFirst();

    assertThat(repository.markFailure(runId, claim.attemptCount(), "SMTP_AUTH_FAILED", true))
        .isTrue();
    assertThat(status(runId)).isEqualTo("FAILED");
    assertThat(
            jdbc.queryForObject(
                "SELECT completed_at IS NOT NULL AND lease_until IS NULL FROM attendance_report_run WHERE id = ?",
                Boolean.class,
                runId))
        .isTrue();
  }

  @Test
  void skipsRunsLockedByAnotherWorkerInsteadOfWaiting() throws Exception {
    UUID runId = createDueRun();
    CountDownLatch lockAcquired = new CountDownLatch(1);
    CountDownLatch releaseLock = new CountDownLatch(1);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    Future<?> locker =
        executor.submit(
            () ->
                new TransactionTemplate(transactionManager)
                    .executeWithoutResult(
                        transaction -> {
                          jdbc.queryForObject(
                              "SELECT id FROM attendance_report_run WHERE id = ? FOR UPDATE",
                              UUID.class,
                              runId);
                          lockAcquired.countDown();
                          try {
                            if (!releaseLock.await(5, TimeUnit.SECONDS)) {
                              throw new IllegalStateException(
                                  "Timed out waiting to release row lock");
                            }
                          } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(
                                "Interrupted while holding row lock", exception);
                          }
                        }));
    try {
      assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(repository.claimDue(10)).isEmpty();
    } finally {
      releaseLock.countDown();
      locker.get(10, TimeUnit.SECONDS);
      executor.shutdownNow();
    }

    assertThat(repository.claimDue(10)).hasSize(1);
  }

  private UUID createDueRun() {
    UUID scheduleId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO attendance_report_schedule (
          id, name, cadence, report_format, local_time, recipient_emails,
          next_run_at, created_by_user_id, updated_by_user_id
        ) VALUES (?, 'Repository test', 'DAILY', 'PDF', ?, '[\"hr@example.test\"]'::jsonb,
                  CURRENT_TIMESTAMP, ?, ?)
        """,
        scheduleId,
        java.sql.Time.valueOf(LocalTime.NOON),
        actorId,
        actorId);
    UUID runId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO attendance_report_run (
          id, schedule_id, period_start, period_end, status, next_attempt_at
        ) VALUES (?, ?, DATE '2026-12-27', DATE '2026-12-27', 'PENDING',
                  CURRENT_TIMESTAMP - INTERVAL '1 second')
        """,
        runId,
        scheduleId);
    return runId;
  }

  private String status(UUID runId) {
    return jdbc.queryForObject(
        "SELECT status FROM attendance_report_run WHERE id = ?", String.class, runId);
  }

  private String failureCode(UUID runId) {
    return jdbc.queryForObject(
        "SELECT failure_code FROM attendance_report_run WHERE id = ?", String.class, runId);
  }
}
