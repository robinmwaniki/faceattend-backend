package com.faceattend.modules.attendance;

import com.faceattend.modules.attendance.AttendanceModels.AttendanceAction;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceChallengeRequest;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceChallengeResponse;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceEventRequest;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceEventResponse;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceScheduleStatus;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.kiosks.KioskModels.KioskPrincipal;
import com.faceattend.modules.notifications.NotificationOutboxService;
import com.faceattend.modules.shifts.ShiftAssignmentService;
import com.faceattend.modules.shifts.ShiftScheduleModels.ResolvedShiftView;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
  private final ShiftAssignmentService shiftAssignments;

  public AttendanceService(
      JdbcTemplate jdbc,
      AttendanceSigningService signingService,
      AuditEventService auditEvents,
      NotificationOutboxService notificationOutbox,
      ShiftAssignmentService shiftAssignments) {
    this.jdbc = jdbc;
    this.signingService = signingService;
    this.auditEvents = auditEvents;
    this.notificationOutbox = notificationOutbox;
    this.shiftAssignments = shiftAssignments;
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
    OpenSessionSnapshot openSession =
        challenge.action() == AttendanceAction.CHECK_OUT
            ? findOpenSessionSnapshot(challenge.employeeId())
            : null;
    boolean hasOpenSession =
        challenge.action() == AttendanceAction.CHECK_OUT
            ? openSession != null
            : findOpenSession(challenge.employeeId()) != null;
    validateActionState(challenge.action(), hasOpenSession);

    // Re-check the short-lived trust window after acquiring the employee/session locks.
    // Lock contention must not allow an expired challenge or assertion to be committed.
    now = nextEventInstant(
        challenge.employeeId(), Instant.now().truncatedTo(ChronoUnit.MICROS));
    if (!challenge.expiresAt().isAfter(now) || !assertion.expiresAt().isAfter(now)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Attendance challenge or recognition assertion expired");
    }

    ScheduleSnapshot schedule =
        challenge.action() == AttendanceAction.CHECK_IN
            ? snapshot(shiftAssignments.resolveForAttendance(challenge.employeeId(), now))
            : openSession.schedule();
    Integer lateMinutes =
        challenge.action() == AttendanceAction.CHECK_IN
                && schedule.status() == AttendanceScheduleStatus.SCHEDULED
            ? AttendancePolicyCalculator.lateMinutes(schedule.graceDeadlineAt(), now)
            : null;
    Integer earlyDepartureMinutes =
        challenge.action() == AttendanceAction.CHECK_OUT
                && schedule.status() == AttendanceScheduleStatus.SCHEDULED
            ? AttendancePolicyCalculator.earlyDepartureMinutes(schedule.scheduledEndAt(), now)
            : null;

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
          liveness_outcome, recognition_assertion_hash, correlation_id, work_date,
          schedule_status, shift_schedule_id, shift_schedule_code, scheduled_start_at,
          scheduled_end_at, grace_deadline_at, grace_period_minutes, holiday_name,
          late_minutes, early_departure_minutes
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PASS', 'MATCH', 'PASS', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
        correlationId,
        java.sql.Date.valueOf(schedule.workDate()),
        schedule.status().name(),
        schedule.shiftScheduleId(),
        schedule.shiftScheduleCode(),
        timestamp(schedule.scheduledStartAt()),
        timestamp(schedule.scheduledEndAt()),
        timestamp(schedule.graceDeadlineAt()),
        schedule.gracePeriodMinutes(),
        schedule.holidayName(),
        lateMinutes,
        earlyDepartureMinutes);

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

    if (lateMinutes != null && lateMinutes > 0) {
      notificationOutbox.enqueueLateArrivalAlert(eventId, "LATE_ARRIVAL");
    }
    if (earlyDepartureMinutes != null && earlyDepartureMinutes > 0) {
      notificationOutbox.enqueueHrAttendanceAlert(eventId, "EARLY_DEPARTURE");
    }

    return new AttendanceEventResponse(
        eventId,
        challenge.employeeId(),
        challenge.action(),
        now,
        kiosk.kioskId(),
        correlationId,
        false,
        schedule.workDate(),
        schedule.status(),
        schedule.shiftScheduleCode(),
        schedule.holidayName(),
        lateMinutes,
        earlyDepartureMinutes);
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

  private Instant nextEventInstant(UUID employeeId, Instant candidate) {
    java.sql.Timestamp latest =
        jdbc.queryForObject(
            "SELECT MAX(occurred_at) FROM attendance_event WHERE employee_id = ?",
            java.sql.Timestamp.class,
            employeeId);
    if (latest == null) {
      return candidate;
    }
    Instant previous = latest.toInstant();
    return candidate.isAfter(previous) ? candidate : previous.plus(1, ChronoUnit.MICROS);
  }

  private OpenSessionSnapshot findOpenSessionSnapshot(UUID employeeId) {
    return jdbc
        .query(
            """
            SELECT e.work_date, e.schedule_status, e.shift_schedule_id,
                   e.shift_schedule_code, e.scheduled_start_at, e.scheduled_end_at,
                   e.grace_deadline_at, e.grace_period_minutes, e.holiday_name
            FROM attendance_session s
            JOIN attendance_event e ON e.id = s.check_in_event_id
            WHERE s.employee_id = ? AND s.status = 'OPEN'
            FOR UPDATE OF s
            """,
            (rs, row) ->
                new OpenSessionSnapshot(
                    new ScheduleSnapshot(
                        rs.getDate("work_date").toLocalDate(),
                        AttendanceScheduleStatus.valueOf(rs.getString("schedule_status")),
                        rs.getObject("shift_schedule_id", UUID.class),
                        rs.getString("shift_schedule_code"),
                        instant(rs.getTimestamp("scheduled_start_at")),
                        instant(rs.getTimestamp("scheduled_end_at")),
                        instant(rs.getTimestamp("grace_deadline_at")),
                        rs.getObject("grace_period_minutes", Integer.class),
                        rs.getString("holiday_name"))),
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
                   recognition_assertion_hash, correlation_id, work_date, schedule_status,
                   shift_schedule_code, holiday_name, late_minutes, early_departure_minutes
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
                    rs.getString("correlation_id"),
                    rs.getDate("work_date").toLocalDate(),
                    AttendanceScheduleStatus.valueOf(rs.getString("schedule_status")),
                    rs.getString("shift_schedule_code"),
                    rs.getString("holiday_name"),
                    rs.getObject("late_minutes", Integer.class),
                    rs.getObject("early_departure_minutes", Integer.class)),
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
        true,
        existing.workDate(),
        existing.scheduleStatus(),
        existing.shiftScheduleCode(),
        existing.holidayName(),
        existing.lateMinutes(),
        existing.earlyDepartureMinutes());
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
      String correlationId,
      LocalDate workDate,
      AttendanceScheduleStatus scheduleStatus,
      String shiftScheduleCode,
      String holidayName,
      Integer lateMinutes,
      Integer earlyDepartureMinutes) {}

  private record OpenSessionSnapshot(ScheduleSnapshot schedule) {}

  private record ScheduleSnapshot(
      LocalDate workDate,
      AttendanceScheduleStatus status,
      UUID shiftScheduleId,
      String shiftScheduleCode,
      Instant scheduledStartAt,
      Instant scheduledEndAt,
      Instant graceDeadlineAt,
      Integer gracePeriodMinutes,
      String holidayName) {}

  private static ScheduleSnapshot snapshot(ResolvedShiftView resolved) {
    AttendanceScheduleStatus status;
    if (resolved.holiday()) {
      status = AttendanceScheduleStatus.HOLIDAY;
    } else if (!resolved.hasAssignment()) {
      status = AttendanceScheduleStatus.UNASSIGNED;
    } else if (!resolved.workingDay()) {
      status = AttendanceScheduleStatus.NON_WORKING_DAY;
    } else if (resolved.scheduled()) {
      status = AttendanceScheduleStatus.SCHEDULED;
    } else {
      status = AttendanceScheduleStatus.UNASSIGNED;
    }
    return new ScheduleSnapshot(
        resolved.workDate(),
        status,
        resolved.shiftScheduleId(),
        resolved.scheduleCode(),
        resolved.startAt(),
        resolved.endAt(),
        resolved.graceDeadline(),
        resolved.hasAssignment() ? resolved.gracePeriodMinutes() : null,
        resolved.holidayName());
  }

  private static java.sql.Timestamp timestamp(Instant value) {
    return value == null ? null : java.sql.Timestamp.from(value);
  }

  private static Instant instant(java.sql.Timestamp value) {
    return value == null ? null : value.toInstant();
  }
}
