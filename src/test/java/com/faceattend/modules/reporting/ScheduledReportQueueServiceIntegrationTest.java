package com.faceattend.modules.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class ScheduledReportQueueServiceIntegrationTest {
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_report_queue_test")
          .withUsername("faceattend_test")
          .withPassword("test-only-password");

  @DynamicPropertySource
  static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private JdbcTemplate jdbc;
  @Autowired private ScheduledReportQueueService queueService;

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
        "scheduled-queue-" + actorId,
        "scheduled-queue-" + actorId);
  }

  @Test
  void materializesOneRunForDueScheduleAndAdvancesNextOccurrence() {
    UUID scheduleId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO attendance_report_schedule (
          id, name, cadence, report_format, local_time, recipient_emails,
          next_run_at, created_by_user_id, updated_by_user_id
        ) VALUES (?, 'Queue integration', 'DAILY', 'PDF', ?,
                  '[\"hr@example.test\"]'::jsonb,
                  CURRENT_TIMESTAMP - INTERVAL '1 minute', ?, ?)
        """,
        scheduleId,
        java.sql.Time.valueOf(LocalTime.NOON),
        actorId,
        actorId);
    Instant dueAt =
        jdbc.queryForObject(
                "SELECT next_run_at FROM attendance_report_schedule WHERE id = ?",
                java.sql.Timestamp.class,
                scheduleId)
            .toInstant();
    Instant previousNextRun = dueAt;

    assertThat(queueService.materializeDueSchedules()).isEqualTo(1);

    LocalDate dueDate = dueAt.atZone(BUSINESS_ZONE).toLocalDate();
    assertThat(
            jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM attendance_report_run
                WHERE schedule_id = ? AND period_start = ? AND period_end = ?
                """,
                Integer.class,
                scheduleId,
                java.sql.Date.valueOf(dueDate.minusDays(1)),
                java.sql.Date.valueOf(dueDate.minusDays(1))))
        .isEqualTo(1);
    Instant nextRun =
        jdbc.queryForObject(
                "SELECT next_run_at FROM attendance_report_schedule WHERE id = ?",
                java.sql.Timestamp.class,
                scheduleId)
            .toInstant();
    assertThat(nextRun).isAfter(previousNextRun);
    assertThat(queueService.materializeDueSchedules()).isZero();
  }
}
