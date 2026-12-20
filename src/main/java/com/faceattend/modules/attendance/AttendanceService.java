package com.faceattend.modules.attendance;

import com.faceattend.modules.attendance.AttendanceModels.AttendanceAction;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceChallengeRequest;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceChallengeResponse;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceEventRequest;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceEventResponse;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.kiosks.KioskModels.KioskPrincipal;
import com.faceattend.modules.notifications.NotificationOutboxService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AttendanceService {
  private static final Duration CHALLENGE_TTL = Duration.ofSeconds(30);

  private final JdbcTemplate jdbc;
  private final AttendanceSigningService signingService;
  private final AuditEventService auditEvents;
  private final NotificationOutboxService notificationOutbox;

  public AttendanceService(
      JdbcTemplate jdbc,
      AttendanceSigningService signingService,
      AuditEventService auditEvents,
      NotificationOutboxService notificationOutbox) {
    this.jdbc = jdbc;
    this.signingService = signingService;
    this.auditEvents = auditEvents;
    this.notificationOutbox = notificationOutbox;
  }

  @PreAuthorize("hasAuthority('ROLE_KIOSK')")
  @Transactional
  public AttendanceChallengeResponse createChallenge(
      AttendanceChallengeRequest request, KioskPrincipal kiosk) {
    lockActiveKiosk(kiosk.kioskId());
    UUID employeeId = request.employeeReference();
    lockEligibleEmployee(employeeId);
    boolean hasOpenSession = findOpenSession(employeeId) != null;
    validateActionState(request.action(), hasOpenSession);

    Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    Instant expiresAt = issuedAt.plus(CHALLENGE_TTL);
    UUID challengeId = UUID.randomUUID();
    String token =
        signingService.signChallenge(
            challengeId, kiosk.kioskId(), employeeId, request.action(), issuedAt, expiresAt);

    jdbc.update(
        """
        INSERT INTO attendance_challenge (id, kiosk_id, employee_id, action, expires_at, created_at)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        challengeId,
        kiosk.kioskId(),
        employeeId,
        request.action().name(),
        java.sql.Timestamp.from(expiresAt),
        java.sql.Timestamp.from(issuedAt));
    return new AttendanceChallengeResponse(challengeId, token, expiresAt, request.action());
  }

  @PreAuthorize("hasAuthority('ROLE_KIOSK')")
  @Transactional
  public AttendanceEventResponse appendEvent(
      AttendanceEventRequest request, KioskPrincipal kiosk) {
    lockActiveKiosk(kiosk.kioskId());
    String assertionHash = sha256(request.recognitionAssertion());
    ExistingEvent previous = findByIdempotencyKey(kiosk.kioskId(), request.idempotencyKey());
    if (previous != null) {
      return replayOrConflict(previous, request.challengeId(), assertionHash);
    }

    AttendanceSigningService.VerifiedRecognitionAssertion assertion =
        signingService.verifyRecognitionAssertion(request.recognitionAssertion());
    if (!assertion.challengeId().equals(request.challengeId())) {
      throw invalidRecognitionResult();
    }

    ChallengeRow challenge = lockChallenge(request.challengeId());
    previous = findByIdempotencyKey(kiosk.kioskId(), request.idempotencyKey());
    if (previous != null) {
      return replayOrConflict(previous, request.challengeId(), assertionHash);
    }

    Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
    if (!challenge.kioskId().equals(kiosk.kioskId())) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "Challenge is not bound to this kiosk");
    }
    if (!challenge.employeeId().equals(assertion.employeeReference())
        || !challenge.id().equals(assertion.challengeId())
        || assertion.issuedAt().isBefore(challenge.createdAt())
        || assertion.issuedAt().isAfter(challenge.expiresAt())
        || assertion.expiresAt().isAfter(challenge.expiresAt())) {
      throw invalidRecognitionResult();
    }
    if (challenge.consumedAt() != null || !challenge.expiresAt().isAfter(now)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Attendance challenge is expired or consumed");
    }

    lockEligibleEmployee(challenge.employeeId());
    boolean hasOpenSession = findOpenSession(challenge.employeeId()) != null;
    validateActionState(challenge.action(), hasOpenSession);

    UUID eventId = UUID.randomUUID();
    String correlationId = MDC.get("correlationId");
    if (correlationId == null || correlationId.isBlank() || correlationId.length() > 128) {
      correlationId = assertion.requestId().toString();
    }

    jdbc.update(
        """
        INSERT INTO attendance_event (
          id, employee_id, kiosk_id, action, occurred_at, challenge_id, idempotency_key,
          recognition_request_id, recognition_model_version, quality_outcome, match_outcome,
          liveness_outcome, recognition_assertion_hash, correlation_id
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PASS', 'MATCH', 'PASS', ?, ?)
        """,
        eventId,
        challenge.employeeId(),
        kiosk.kioskId(),
        challenge.action().name(),
        java.sql.Timestamp.from(now),
        challenge.id(),
        request.idempotencyKey(),
        assertion.requestId(),
        assertion.modelVersion(),
        assertionHash,
        correlationId);

    if (challenge.action() == AttendanceAction.CHECK_IN) {
      jdbc.update(
          """
          INSERT INTO attendance_session (
            id, employee_id, check_in_event_id, started_at, status
          ) VALUES (?, ?, ?, ?, 'OPEN')
          """,
          UUID.randomUUID(),
          challenge.employeeId(),
          eventId,
          java.sql.Timestamp.from(now));
    } else {
      int updated =
          jdbc.update(
              """
              UPDATE attendance_session
              SET check_out_event_id = ?, ended_at = ?, status = 'CLOSED',
                  updated_at = CURRENT_TIMESTAMP
              WHERE employee_id = ? AND status = 'OPEN'
              """,
              eventId,
              java.sql.Timestamp.from(now),
              challenge.employeeId());
      if (updated != 1) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "No open attendance session exists");
      }
    }

    int consumed =
        jdbc.update(
            """
            UPDATE attendance_challenge
            SET consumed_at = ?
            WHERE id = ? AND consumed_at IS NULL AND expires_at > ?
            """,
            java.sql.Timestamp.from(now),
            challenge.id(),
            java.sql.Timestamp.from(now));
    if (consumed != 1) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Attendance challenge is expired or consumed");
    }

    String previousCorrelationId = MDC.get("correlationId");
    MDC.put("correlationId", correlationId);
    try {
      auditEvents.record(
          null,
          challenge.action() == AttendanceAction.CHECK_IN
              ? "ATTENDANCE_CHECKED_IN"
              : "ATTENDANCE_CHECKED_OUT",
          "ATTENDANCE_EVENT",
          eventId,
          "SUCCESS");
    } finally {
      if (previousCorrelationId == null) {
        MDC.remove("correlationId");
      } else {
        MDC.put("correlationId", previousCorrelationId);
      }
    }

    notificationOutbox.enqueueAttendanceEvent(
        eventId, challenge.employeeId(), kiosk.kioskId(), challenge.action().name(), now);

    return new AttendanceEventResponse(
        eventId,
        challenge.employeeId(),
        challenge.action(),
        now,
        kiosk.kioskId(),
        correlationId,
        false);
  }


  private void lockActiveKiosk(UUID kioskId) {
    List<UUID> activeKiosks =
        jdbc.query(
            "SELECT id FROM kiosk WHERE id = ? AND status = 'ACTIVE' FOR UPDATE",
            (rs, row) -> rs.getObject("id", UUID.class),
            kioskId);
    if (activeKiosks.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Kiosk is not active");
    }
  }

  private void lockEligibleEmployee(UUID employeeId) {
    List<UUID> matches =
        jdbc.query(
            """
            SELECT e.id
            FROM employee e
            JOIN department d ON d.id = e.department_id
            WHERE e.id = ?
              AND e.active = TRUE
              AND e.employment_status = 'ACTIVE'
              AND d.active = TRUE
            FOR UPDATE OF e
            """,
            (rs, row) -> rs.getObject("id", UUID.class),
            employeeId);
    if (matches.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Eligible employee not found");
    }
  }

  private UUID findOpenSession(UUID employeeId) {
    return jdbc
        .query(
            """
            SELECT id FROM attendance_session
            WHERE employee_id = ? AND status = 'OPEN'
            FOR UPDATE
            """,
            (rs, row) -> rs.getObject("id", UUID.class),
            employeeId)
        .stream()
        .findFirst()
        .orElse(null);
  }

  private static void validateActionState(AttendanceAction action, boolean hasOpenSession) {
    if (action == AttendanceAction.CHECK_IN && hasOpenSession) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Employee already has an open attendance session");
    }
    if (action == AttendanceAction.CHECK_OUT && !hasOpenSession) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Employee has no open attendance session");
    }
  }

  private ChallengeRow lockChallenge(UUID challengeId) {
    return jdbc
        .query(
            """
            SELECT id, kiosk_id, employee_id, action, expires_at, consumed_at, created_at
            FROM attendance_challenge
            WHERE id = ?
            FOR UPDATE
            """,
            (rs, row) ->
                new ChallengeRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject("kiosk_id", UUID.class),
                    rs.getObject("employee_id", UUID.class),
                    AttendanceAction.valueOf(rs.getString("action")),
                    rs.getTimestamp("expires_at").toInstant(),
                    rs.getTimestamp("consumed_at") == null
                        ? null
                        : rs.getTimestamp("consumed_at").toInstant(),
                    rs.getTimestamp("created_at").toInstant()),
            challengeId)
        .stream()
        .findFirst()
        .orElseThrow(
            () ->
                new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Attendance challenge not found"));
  }

  private ExistingEvent findByIdempotencyKey(UUID kioskId, UUID idempotencyKey) {
    return jdbc
        .query(
            """
            SELECT id, employee_id, kiosk_id, action, occurred_at, challenge_id,
                   recognition_assertion_hash, correlation_id
            FROM attendance_event
            WHERE kiosk_id = ? AND idempotency_key = ?
            """,
            (rs, row) ->
                new ExistingEvent(
                    rs.getObject("id", UUID.class),
                    rs.getObject("employee_id", UUID.class),
                    rs.getObject("kiosk_id", UUID.class),
                    AttendanceAction.valueOf(rs.getString("action")),
                    rs.getTimestamp("occurred_at").toInstant(),
                    rs.getObject("challenge_id", UUID.class),
                    rs.getString("recognition_assertion_hash").trim(),
                    rs.getString("correlation_id")),
            kioskId,
            idempotencyKey)
        .stream()
        .findFirst()
        .orElse(null);
  }

  private static AttendanceEventResponse replayOrConflict(
      ExistingEvent existing, UUID challengeId, String assertionHash) {
    if (!existing.challengeId().equals(challengeId)
        || !MessageDigest.isEqual(
            existing.assertionHash().getBytes(StandardCharsets.US_ASCII),
            assertionHash.getBytes(StandardCharsets.US_ASCII))) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Idempotency key was already used for a different request");
    }
    return new AttendanceEventResponse(
        existing.id(),
        existing.employeeId(),
        existing.action(),
        existing.occurredAt(),
        existing.kioskId(),
        existing.correlationId(),
        true);
  }

  private static ResponseStatusException invalidRecognitionResult() {
    return new ResponseStatusException(
        HttpStatus.UNPROCESSABLE_ENTITY,
        "Recognition assertion does not match the attendance challenge");
  }

  private static String sha256(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }

  private record ChallengeRow(
      UUID id,
      UUID kioskId,
      UUID employeeId,
      AttendanceAction action,
      Instant expiresAt,
      Instant consumedAt,
      Instant createdAt) {}

  private record ExistingEvent(
      UUID id,
      UUID employeeId,
      UUID kioskId,
      AttendanceAction action,
      Instant occurredAt,
      UUID challengeId,
      String assertionHash,
      String correlationId) {}
}
