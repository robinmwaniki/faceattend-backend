package com.faceattend.modules.notifications;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class NotificationOutboxRepository {
  private final JdbcTemplate jdbc;
  private final int maxAttempts;
  private final int retryBaseSeconds;
  private final int retryMaxSeconds;
  private final int processingLeaseSeconds;

  public NotificationOutboxRepository(
      JdbcTemplate jdbc,
      @Value("${faceattend.notifications.max-attempts:5}") int maxAttempts,
      @Value("${faceattend.notifications.retry-base-seconds:30}") int retryBaseSeconds,
      @Value("${faceattend.notifications.retry-max-seconds:3600}") int retryMaxSeconds,
      @Value("${faceattend.notifications.processing-lease-seconds:300}") int processingLeaseSeconds) {
    this.jdbc = jdbc;
    this.maxAttempts = Math.max(1, Math.min(maxAttempts, 10));
    this.retryBaseSeconds = Math.max(1, retryBaseSeconds);
    this.retryMaxSeconds = Math.max(this.retryBaseSeconds, retryMaxSeconds);
    this.processingLeaseSeconds = Math.max(30, processingLeaseSeconds);
  }

  @Transactional
  public List<OutboxMessage> claimDue(int limit) {
    jdbc.update(
        """
        UPDATE notification_outbox
        SET status = 'FAILED',
            processing_started_at = NULL,
            last_error_code = 'RETRY_LIMIT_EXCEEDED',
            updated_at = CURRENT_TIMESTAMP
        WHERE attempt_count >= max_attempts
          AND (
            (status = 'PENDING' AND next_attempt_at <= CURRENT_TIMESTAMP)
            OR (status = 'PROCESSING'
                AND processing_started_at < CURRENT_TIMESTAMP - (? * INTERVAL '1 second'))
          )
        """,
        processingLeaseSeconds);

    return jdbc.query(
        """
        WITH due AS (
          SELECT id
          FROM notification_outbox
          WHERE attempt_count < max_attempts
            AND (
              (status = 'PENDING' AND next_attempt_at <= CURRENT_TIMESTAMP)
              OR (status = 'PROCESSING'
                  AND processing_started_at < CURRENT_TIMESTAMP - (? * INTERVAL '1 second'))
            )
          ORDER BY next_attempt_at, created_at
          FOR UPDATE SKIP LOCKED
          LIMIT ?
        )
        UPDATE notification_outbox AS outbox
        SET status = 'PROCESSING',
            attempt_count = outbox.attempt_count + 1,
            processing_started_at = CURRENT_TIMESTAMP,
            updated_at = CURRENT_TIMESTAMP
        FROM due
        WHERE outbox.id = due.id
        RETURNING outbox.id, outbox.notification_type, outbox.recipient_email,
                  outbox.subject, outbox.payload::text AS payload_json, outbox.attempt_count
        """,
        (rs, row) ->
            new OutboxMessage(
                rs.getObject("id", UUID.class),
                rs.getString("notification_type"),
                rs.getString("recipient_email"),
                rs.getString("subject"),
                rs.getString("payload_json"),
                rs.getInt("attempt_count")),
        processingLeaseSeconds,
        Math.max(1, Math.min(limit, 100)));
  }

  @Transactional
  public void markSent(UUID id) {
    jdbc.update(
        """
        UPDATE notification_outbox
        SET status = 'SENT',
            sent_at = CURRENT_TIMESTAMP,
            processing_started_at = NULL,
            last_error_code = NULL,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = ? AND status = 'PROCESSING'
        """,
        id);
  }

  @Transactional
  public void markFailure(UUID id, int attemptCount, String errorCode, boolean permanent) {
    boolean exhausted = attemptCount >= maxAttempts;
    boolean terminal = permanent || exhausted;
    long delaySeconds = retryDelaySeconds(attemptCount);
    String safeCode = safeErrorCode(errorCode);

    jdbc.update(
        """
        UPDATE notification_outbox
        SET status = ?,
            next_attempt_at = CASE
              WHEN ? THEN next_attempt_at
              ELSE CURRENT_TIMESTAMP + (? * INTERVAL '1 second')
            END,
            processing_started_at = NULL,
            last_error_code = ?,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = ? AND status = 'PROCESSING'
        """,
        terminal ? "FAILED" : "PENDING",
        terminal,
        delaySeconds,
        safeCode,
        id);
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

  private static String safeErrorCode(String value) {
    if (value == null || !value.matches("[A-Z0-9_]{1,64}")) {
      return "DELIVERY_FAILED";
    }
    return value;
  }

  public record OutboxMessage(
      UUID id,
      String notificationType,
      String recipientEmail,
      String subject,
      String payloadJson,
      int attemptCount) {}
}
