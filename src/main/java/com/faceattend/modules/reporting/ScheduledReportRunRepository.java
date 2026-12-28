package com.faceattend.modules.reporting;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ScheduledReportRunRepository {
  private final JdbcTemplate jdbc;
  private final int maxAttempts;
  private final int retryBaseSeconds;
  private final int retryMaxSeconds;
  private final int leaseSeconds;

  public ScheduledReportRunRepository(
      JdbcTemplate jdbc,
      @Value("${faceattend.reporting.scheduler.max-attempts:5}") int maxAttempts,
      @Value("${faceattend.reporting.scheduler.retry-base-seconds:60}") int retryBaseSeconds,
      @Value("${faceattend.reporting.scheduler.retry-max-seconds:3600}") int retryMaxSeconds,
      @Value("${faceattend.reporting.scheduler.processing-lease-seconds:900}") int leaseSeconds) {
    this.jdbc = jdbc;
    this.maxAttempts = Math.max(1, Math.min(maxAttempts, 5));
    this.retryBaseSeconds = Math.max(1, retryBaseSeconds);
    this.retryMaxSeconds = Math.max(this.retryBaseSeconds, retryMaxSeconds);
    this.leaseSeconds = Math.max(30, leaseSeconds);
  }

  @Transactional
  public List<ClaimedReportRun> claimDue(int requestedLimit) {
    jdbc.update(
        """
        UPDATE attendance_report_run
        SET status = 'FAILED',
            lease_until = NULL,
            completed_at = CURRENT_TIMESTAMP,
            failure_code = 'RETRY_LIMIT_EXCEEDED',
            failure_detail = 'Maximum scheduled report attempts reached',
            updated_at = CURRENT_TIMESTAMP
        WHERE attempt_count >= ?
          AND (
            (status IN ('PENDING', 'RETRY') AND next_attempt_at <= CURRENT_TIMESTAMP)
            OR (status = 'PROCESSING' AND lease_until <= CURRENT_TIMESTAMP)
          )
        """,
        maxAttempts);

    return jdbc.query(
        """
        WITH due AS (
          SELECT run.id
          FROM attendance_report_run run
          WHERE run.attempt_count < ?
            AND (
              (run.status IN ('PENDING', 'RETRY') AND run.next_attempt_at <= CURRENT_TIMESTAMP)
              OR (run.status = 'PROCESSING' AND run.lease_until <= CURRENT_TIMESTAMP)
            )
          ORDER BY run.next_attempt_at, run.created_at, run.id
          LIMIT ?
          FOR UPDATE OF run SKIP LOCKED
        )
        UPDATE attendance_report_run AS run
        SET status = 'PROCESSING',
            attempt_count = run.attempt_count + 1,
            started_at = CURRENT_TIMESTAMP,
            lease_until = CURRENT_TIMESTAMP + (? * INTERVAL '1 second'),
            failure_code = NULL,
            failure_detail = NULL,
            updated_at = CURRENT_TIMESTAMP
        FROM due, attendance_report_schedule AS schedule
        WHERE run.id = due.id
          AND schedule.id = run.schedule_id
        RETURNING run.id, run.period_start, run.period_end, run.attempt_count,
                  schedule.name AS schedule_name, schedule.report_format,
                  schedule.recipient_emails::text AS recipient_emails_json,
                  schedule.employee_id
        """,
        (rs, row) ->
            new ClaimedReportRun(
                rs.getObject("id", UUID.class),
                rs.getString("schedule_name"),
                rs.getString("report_format"),
                rs.getString("recipient_emails_json"),
                rs.getObject("employee_id", UUID.class),
                rs.getDate("period_start").toLocalDate(),
                rs.getDate("period_end").toLocalDate(),
                rs.getInt("attempt_count")),
        maxAttempts,
        Math.max(1, Math.min(requestedLimit, 50)),
        leaseSeconds);
  }

  @Transactional(readOnly = true)
  public Set<String> currentlyAuthorizedRecipients() {
    return Set.copyOf(
        jdbc.queryForList(
            """
            SELECT DISTINCT lower(trim(ua.email))
            FROM user_account ua
            JOIN user_role ur ON ur.user_id = ua.id
            JOIN role r ON r.id = ur.role_id
            WHERE r.code IN ('HR_MANAGER', 'SUPER_ADMIN')
              AND ua.status = 'ACTIVE'
              AND ua.email IS NOT NULL
              AND length(trim(ua.email)) > 0
            """,
            String.class));
  }

  @Transactional(readOnly = true)
  public boolean ownsActiveLease(UUID runId, int attemptCount) {
    Boolean active =
        jdbc.queryForObject(
            """
            SELECT EXISTS (
              SELECT 1
              FROM attendance_report_run
              WHERE id = ?
                AND status = 'PROCESSING'
                AND attempt_count = ?
                AND lease_until > CURRENT_TIMESTAMP
            )
            """,
            Boolean.class,
            runId,
            attemptCount);
    return Boolean.TRUE.equals(active);
  }

  @Transactional
  public boolean markSent(UUID runId, int attemptCount) {
    return jdbc.update(
            """
            UPDATE attendance_report_run
            SET status = 'SENT',
                completed_at = CURRENT_TIMESTAMP,
                lease_until = NULL,
                failure_code = NULL,
                failure_detail = NULL,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = ?
              AND status = 'PROCESSING'
              AND attempt_count = ?
              AND lease_until > CURRENT_TIMESTAMP
            """,
            runId,
            attemptCount)
        == 1;
  }

  @Transactional
  public boolean markFailure(
      UUID runId, int attemptCount, String failureCode, boolean permanent) {
    String safeCode = safeFailureCode(failureCode);
    return jdbc.update(
            """
            UPDATE attendance_report_run
            SET status = CASE
                  WHEN ? OR attempt_count >= ? THEN 'FAILED'
                  ELSE 'RETRY'
                END,
                next_attempt_at = CASE
                  WHEN ? OR attempt_count >= ? THEN next_attempt_at
                  ELSE CURRENT_TIMESTAMP + (? * INTERVAL '1 second')
                END,
                lease_until = NULL,
                completed_at = CASE
                  WHEN ? OR attempt_count >= ? THEN CURRENT_TIMESTAMP
                  ELSE NULL
                END,
                failure_code = ?,
                failure_detail = 'Scheduled report processing failed; inspect the run failure code.',
                updated_at = CURRENT_TIMESTAMP
            WHERE id = ?
              AND status = 'PROCESSING'
              AND attempt_count = ?
              AND lease_until > CURRENT_TIMESTAMP
            """,
            permanent,
            maxAttempts,
            permanent,
            maxAttempts,
            retryDelaySeconds(attemptCount),
            permanent,
            maxAttempts,
            safeCode,
            runId,
            attemptCount)
        == 1;
  }

  long retryDelaySeconds(int attemptCount) {
    int exponent = Math.min(Math.max(attemptCount - 1, 0), 20);
    long multiplier = 1L << exponent;
    long delay;
    try {
      delay = Math.multiplyExact((long) retryBaseSeconds, multiplier);
    } catch (ArithmeticException exception) {
      delay = retryMaxSeconds;
    }
    return Math.min(delay, retryMaxSeconds);
  }

  private static String safeFailureCode(String value) {
    if (value == null || !value.matches("[A-Z0-9_]{1,64}")) {
      return "SCHEDULED_REPORT_FAILED";
    }
    return value;
  }

  public record ClaimedReportRun(
      UUID id,
      String scheduleName,
      String reportFormat,
      String recipientEmailsJson,
      UUID employeeReference,
      LocalDate periodStart,
      LocalDate periodEnd,
      int attemptCount) {}
}
