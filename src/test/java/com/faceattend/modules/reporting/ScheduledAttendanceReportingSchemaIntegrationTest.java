package com.faceattend.modules.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalTime;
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
class ScheduledAttendanceReportingSchemaIntegrationTest {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_scheduled_reporting_test")
          .withUsername("faceattend_test")
          .withPassword("test-only-password");

  @DynamicPropertySource
  static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private JdbcTemplate jdbc;

  private UUID actorId;

  @BeforeEach
  void setUp() {
    actorId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO user_account (
          id, username, username_normalized, password_hash, status, failed_login_attempts
        ) VALUES (?, ?, ?, ?, 'ACTIVE', 0)
        """,
        actorId,
        "report-scheduler-" + actorId,
        "report-scheduler-" + actorId,
        "test-only-password-hash");
  }

  @Test
  void storesUtcDueInstantAndCreatesOneRunPerSchedulePeriod() {
    UUID scheduleId = createSchedule("DAILY", null, null);
    Instant nextRun = Instant.parse("2026-12-28T02:00:00Z");
    jdbc.update(
        "UPDATE attendance_report_schedule SET next_run_at = ? WHERE id = ?",
        java.sql.Timestamp.from(nextRun),
        scheduleId);
    assertThat(
            jdbc.queryForObject(
                    "SELECT next_run_at FROM attendance_report_schedule WHERE id = ?",
                    java.sql.Timestamp.class,
                    scheduleId)
                .toInstant())
        .isEqualTo(nextRun);

    UUID runId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO attendance_report_run (id, schedule_id, period_start, period_end)
        VALUES (?, ?, DATE '2026-12-27', DATE '2026-12-27')
        """,
        runId,
        scheduleId);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO attendance_report_run (id, schedule_id, period_start, period_end)
                    VALUES (?, ?, DATE '2026-12-27', DATE '2026-12-27')
                    """,
                    UUID.randomUUID(),
                    scheduleId))
        .hasMessageContaining("uq_attendance_report_run_period");
  }

  @Test
  void rejectsInvalidMonthlyDayAndUnsupportedTimeZone() {
    assertThatThrownBy(() -> createSchedule("MONTHLY", null, 29))
        .hasMessageContaining("ck_attendance_report_schedule_monthly_day");
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO attendance_report_schedule (
                      id, name, cadence, report_format, local_time, time_zone,
                      recipient_emails, next_run_at, created_by_user_id, updated_by_user_id
                    ) VALUES (?, 'Invalid zone', 'DAILY', 'PDF', ?, 'UTC',
                              '[\"hr@example.test\"]'::jsonb, CURRENT_TIMESTAMP, ?, ?)
                    """,
                    UUID.randomUUID(),
                    java.sql.Time.valueOf(LocalTime.NOON),
                    actorId,
                    actorId))
        .hasMessageContaining("ck_attendance_report_schedule_timezone");
  }

  @Test
  void rejectsProcessingRunWithoutLease() {
    UUID scheduleId = createSchedule("DAILY", null, null);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO attendance_report_run (
                      id, schedule_id, period_start, period_end, status
                    ) VALUES (?, ?, DATE '2026-12-27', DATE '2026-12-27', 'PROCESSING')
                    """,
                    UUID.randomUUID(),
                    scheduleId))
        .hasMessageContaining("ck_attendance_report_run_lease");
  }

  @Test
  void capsRecipientCountAndRunAttemptsAtDatabaseBoundary() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO attendance_report_schedule (
                      id, name, cadence, report_format, local_time, recipient_emails,
                      next_run_at, created_by_user_id, updated_by_user_id
                    ) VALUES (?, 'Too many recipients', 'DAILY', 'PDF', ?, ?::jsonb,
                              CURRENT_TIMESTAMP, ?, ?)
                    """,
                    UUID.randomUUID(),
                    java.sql.Time.valueOf(LocalTime.NOON),
                    recipientsJson(21),
                    actorId,
                    actorId))
        .hasMessageContaining("ck_attendance_report_schedule_recipients");

    UUID scheduleId = createSchedule("DAILY", null, null);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO attendance_report_run (
                      id, schedule_id, period_start, period_end, attempt_count
                    ) VALUES (?, ?, DATE '2026-12-27', DATE '2026-12-27', 6)
                    """,
                    UUID.randomUUID(),
                    scheduleId))
        .hasMessageContaining("ck_attendance_report_run_attempts");
  }

  private UUID createSchedule(String cadence, Integer weeklyDay, Integer monthlyDay) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO attendance_report_schedule (
          id, name, cadence, report_format, local_time, weekly_day, monthly_day,
          recipient_emails, next_run_at, created_by_user_id, updated_by_user_id
        ) VALUES (?, ?, ?, 'PDF', ?, ?, ?, '[\"hr@example.test\"]'::jsonb,
                  CURRENT_TIMESTAMP, ?, ?)
        """,
        id,
        "Test " + cadence,
        cadence,
        java.sql.Time.valueOf(LocalTime.NOON),
        weeklyDay,
        monthlyDay,
        actorId,
        actorId);
    return id;
  }

  private static String recipientsJson(int count) {
    return java.util.stream.IntStream.range(0, count)
        .mapToObj(index -> "\"hr" + index + "@example.test\"")
        .collect(java.util.stream.Collectors.joining(",", "[", "]"));
  }
}
