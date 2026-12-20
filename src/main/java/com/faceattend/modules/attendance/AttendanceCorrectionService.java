package com.faceattend.modules.attendance;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.AttendanceCorrectionPage;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.AttendanceCorrectionResponse;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.CorrectionField;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.CorrectionStatus;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.CreateAttendanceCorrectionRequest;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.ReviewAttendanceCorrectionRequest;
import com.faceattend.modules.audit.AuditEventService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
public class AttendanceCorrectionService {
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");
  private static final int MAX_PAGE_SIZE = 100;
  private static final String CORRECTION_SELECT =
      """
      SELECT id, session_id, employee_id, field, before_value, requested_value, reason,
             status, requested_by_user_id, reviewed_by_user_id, reviewed_at, review_note,
             correlation_id, created_at
      FROM attendance_correction
      """;

  private final JdbcTemplate jdbc;
  private final AuditEventService auditEvents;

  public AttendanceCorrectionService(JdbcTemplate jdbc, AuditEventService auditEvents) {
    this.jdbc = jdbc;
    this.auditEvents = auditEvents;
  }

  @Transactional
  public AttendanceCorrectionResponse request(
      CreateAttendanceCorrectionRequest request, Principal actor) {
    Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
    validateRequestedAt(request.requestedAt(), now);

    SessionHeader header = loadSessionHeader(request.sessionId());
    EmployeeRecord employee = lockEmployee(header.employeeId());
    SessionRecord session = lockSession(request.sessionId());
    if (!session.employeeId().equals(header.employeeId())) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Attendance session changed");
    }

    validateFieldAvailability(request.field(), session);
    Instant beforeValue = currentValue(request.field(), session);
    if (beforeValue.equals(request.requestedAt())) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "The requested correction does not change the timestamp");
    }

    UUID sourceEventId = sourceEventId(request.field(), session);
    Instant originalEventAt = loadOriginalEventTime(sourceEventId);
    validateSameBusinessDate(originalEventAt, request.requestedAt());
    validateHireDate(employee.hireDate(), request.requestedAt());

    Instant effectiveStart =
        request.field() == CorrectionField.CHECK_IN ? request.requestedAt() : session.startedAt();
    Instant effectiveEnd =
        request.field() == CorrectionField.CHECK_OUT ? request.requestedAt() : session.endedAt();
    validateTimeOrder(effectiveStart, effectiveEnd);
    validateNoOverlap(session.employeeId(), session.id(), effectiveStart, effectiveEnd);

    UUID correctionId = UUID.randomUUID();
    String correlationId = correlationId();
    try {
      jdbc.update(
          """
          INSERT INTO attendance_correction (
            id, session_id, employee_id, field, before_value, requested_value,
            reason, status, requested_by_user_id, correlation_id
          ) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)
          """,
          correctionId,
          session.id(),
          session.employeeId(),
          request.field().name(),
          Timestamp.from(beforeValue),
          Timestamp.from(request.requestedAt()),
          request.reason().trim(),
          actor.userId(),
          correlationId);
    } catch (DuplicateKeyException exception) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "A pending correction already exists for this session field");
    }

    auditEvents.record(
        actor.userId(),
        "ATTENDANCE_CORRECTION_REQUESTED",
        "ATTENDANCE_CORRECTION",
        correctionId,
        "SUCCESS");
    return findCorrection(correctionId);
  }

  @Transactional(readOnly = true)
  public AttendanceCorrectionPage list(CorrectionStatus status, int page, int size) {
    validatePage(page, size);
    String where = status == null ? "" : " WHERE status = ?";
    List<Object> filterArguments = new ArrayList<>();
    if (status != null) {
      filterArguments.add(status.name());
    }

    Long total =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_correction" + where,
            Long.class,
            filterArguments.toArray());
    List<Object> queryArguments = new ArrayList<>(filterArguments);
    queryArguments.add(size);
    queryArguments.add(Math.multiplyExact((long) page, size));
    List<AttendanceCorrectionResponse> content =
        jdbc.query(
            CORRECTION_SELECT
                + where
                + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
            (rs, row) -> mapCorrection(rs),
            queryArguments.toArray());
    long totalElements = total == null ? 0L : total;
    int totalPages = totalElements == 0 ? 0 : Math.toIntExact((totalElements + size - 1) / size);
    return new AttendanceCorrectionPage(content, page, size, totalElements, totalPages);
  }

  @Transactional(readOnly = true)
  public AttendanceCorrectionResponse get(UUID correctionId) {
    return findCorrection(correctionId);
  }

  @Transactional
  public AttendanceCorrectionResponse approve(
      UUID correctionId, ReviewAttendanceCorrectionRequest request, Principal reviewer) {
    CorrectionHeader header = loadCorrectionHeader(correctionId);
    lockEmployee(header.employeeId());
    SessionRecord session = lockSession(header.sessionId());
    CorrectionRecord correction = lockCorrection(correctionId);
    ensureCorrectionMatchesHeader(correction, header);
    ensurePending(correction);
    ensureDifferentReviewer(correction, reviewer);

    validateFieldAvailability(correction.field(), session);
    Instant current = currentValue(correction.field(), session);
    if (!current.equals(correction.beforeValue())) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "The attendance timestamp changed after this correction was requested");
    }

    Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
    validateRequestedAt(correction.requestedValue(), now);
    Instant originalEventAt = loadOriginalEventTime(sourceEventId(correction.field(), session));
    validateSameBusinessDate(originalEventAt, correction.requestedValue());
    validateHireDate(lockEmployeeHireDate(header.employeeId()), correction.requestedValue());

    Instant effectiveStart =
        correction.field() == CorrectionField.CHECK_IN
            ? correction.requestedValue()
            : session.startedAt();
    Instant effectiveEnd =
        correction.field() == CorrectionField.CHECK_OUT
            ? correction.requestedValue()
            : session.endedAt();
    validateTimeOrder(effectiveStart, effectiveEnd);
    validateNoOverlap(session.employeeId(), session.id(), effectiveStart, effectiveEnd);

    int sessionUpdated;
    if (correction.field() == CorrectionField.CHECK_IN) {
      sessionUpdated =
          jdbc.update(
              """
              UPDATE attendance_session
              SET started_at = ?, updated_at = CURRENT_TIMESTAMP
              WHERE id = ? AND employee_id = ?
              """,
              Timestamp.from(correction.requestedValue()),
              session.id(),
              session.employeeId());
    } else {
      sessionUpdated =
          jdbc.update(
              """
              UPDATE attendance_session
              SET ended_at = ?, updated_at = CURRENT_TIMESTAMP
              WHERE id = ? AND employee_id = ? AND status = 'CLOSED'
              """,
              Timestamp.from(correction.requestedValue()),
              session.id(),
              session.employeeId());
    }
    if (sessionUpdated != 1) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Attendance session changed");
    }

    int correctionUpdated =
        jdbc.update(
            """
            UPDATE attendance_correction
            SET status = 'APPROVED', reviewed_by_user_id = ?, reviewed_at = ?,
                review_note = ?, updated_at = CURRENT_TIMESTAMP
            WHERE id = ? AND status = 'PENDING'
            """,
            reviewer.userId(),
            Timestamp.from(now),
            normalizeNote(request.note()),
            correctionId);
    if (correctionUpdated != 1) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Correction is no longer pending");
    }

    auditEvents.record(
        reviewer.userId(),
        "ATTENDANCE_CORRECTION_APPROVED",
        "ATTENDANCE_CORRECTION",
        correctionId,
        "SUCCESS");
    return findCorrection(correctionId);
  }

  @Transactional
  public AttendanceCorrectionResponse reject(
      UUID correctionId, ReviewAttendanceCorrectionRequest request, Principal reviewer) {
    CorrectionHeader header = loadCorrectionHeader(correctionId);
    lockEmployee(header.employeeId());
    lockSession(header.sessionId());
    CorrectionRecord correction = lockCorrection(correctionId);
    ensureCorrectionMatchesHeader(correction, header);
    ensurePending(correction);
    ensureDifferentReviewer(correction, reviewer);

    Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
    int updated =
        jdbc.update(
            """
            UPDATE attendance_correction
            SET status = 'REJECTED', reviewed_by_user_id = ?, reviewed_at = ?,
                review_note = ?, updated_at = CURRENT_TIMESTAMP
            WHERE id = ? AND status = 'PENDING'
            """,
            reviewer.userId(),
            Timestamp.from(now),
            normalizeNote(request.note()),
            correctionId);
    if (updated != 1) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Correction is no longer pending");
    }

    auditEvents.record(
        reviewer.userId(),
        "ATTENDANCE_CORRECTION_REJECTED",
        "ATTENDANCE_CORRECTION",
        correctionId,
        "SUCCESS");
    return findCorrection(correctionId);
  }

  private SessionHeader loadSessionHeader(UUID sessionId) {
    return jdbc
        .query(
            "SELECT employee_id FROM attendance_session WHERE id = ?",
            (rs, row) -> new SessionHeader(sessionId, rs.getObject("employee_id", UUID.class)),
            sessionId)
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attendance session not found"));
  }

  private EmployeeRecord lockEmployee(UUID employeeId) {
    return jdbc
        .query(
            "SELECT hire_date FROM employee WHERE id = ? FOR UPDATE",
            (rs, row) -> new EmployeeRecord(rs.getDate("hire_date").toLocalDate()),
            employeeId)
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found"));
  }

  private LocalDate lockEmployeeHireDate(UUID employeeId) {
    return lockEmployee(employeeId).hireDate();
  }

  private SessionRecord lockSession(UUID sessionId) {
    return jdbc
        .query(
            """
            SELECT id, employee_id, check_in_event_id, check_out_event_id,
                   started_at, ended_at, status
            FROM attendance_session
            WHERE id = ?
            FOR UPDATE
            """,
            (rs, row) ->
                new SessionRecord(
                    rs.getObject("id", UUID.class),
                    rs.getObject("employee_id", UUID.class),
                    rs.getObject("check_in_event_id", UUID.class),
                    rs.getObject("check_out_event_id", UUID.class),
                    rs.getTimestamp("started_at").toInstant(),
                    instant(rs.getTimestamp("ended_at")),
                    rs.getString("status")),
            sessionId)
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attendance session not found"));
  }

  private CorrectionHeader loadCorrectionHeader(UUID correctionId) {
    return jdbc
        .query(
            "SELECT session_id, employee_id FROM attendance_correction WHERE id = ?",
            (rs, row) ->
                new CorrectionHeader(
                    correctionId,
                    rs.getObject("session_id", UUID.class),
                    rs.getObject("employee_id", UUID.class)),
            correctionId)
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attendance correction not found"));
  }

  private CorrectionRecord lockCorrection(UUID correctionId) {
    return jdbc
        .query(
            CORRECTION_SELECT + " WHERE id = ? FOR UPDATE",
            (rs, row) -> mapCorrectionRecord(rs),
            correctionId)
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attendance correction not found"));
  }

  private AttendanceCorrectionResponse findCorrection(UUID correctionId) {
    return jdbc
        .query(
            CORRECTION_SELECT + " WHERE id = ?",
            (rs, row) -> mapCorrection(rs),
            correctionId)
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attendance correction not found"));
  }

  private Instant loadOriginalEventTime(UUID eventId) {
    return jdbc
        .query(
            "SELECT occurred_at FROM attendance_event WHERE id = ?",
            (rs, row) -> rs.getTimestamp("occurred_at").toInstant(),
            eventId)
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.CONFLICT, "Attendance event is missing"));
  }

  private void validateFieldAvailability(CorrectionField field, SessionRecord session) {
    if (field == CorrectionField.CHECK_OUT && !"CLOSED".equals(session.status())) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "A check-out correction requires a closed attendance session");
    }
    if (field == CorrectionField.CHECK_OUT && session.endedAt() == null) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Attendance session has no check-out");
    }
  }

  private static Instant currentValue(CorrectionField field, SessionRecord session) {
    return field == CorrectionField.CHECK_IN ? session.startedAt() : session.endedAt();
  }

  private static UUID sourceEventId(CorrectionField field, SessionRecord session) {
    return field == CorrectionField.CHECK_IN
        ? session.checkInEventId()
        : session.checkOutEventId();
  }

  private static void validateRequestedAt(Instant requestedAt, Instant now) {
    if (requestedAt == null || requestedAt.isAfter(now)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "A correction timestamp cannot be in the future");
    }
  }

  private static void validateSameBusinessDate(Instant original, Instant requested) {
    LocalDate originalDate = original.atZone(BUSINESS_ZONE).toLocalDate();
    LocalDate requestedDate = requested.atZone(BUSINESS_ZONE).toLocalDate();
    if (!originalDate.equals(requestedDate)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "A correction cannot move an attendance event to another Nairobi business date");
    }
  }

  private static void validateHireDate(LocalDate hireDate, Instant requestedAt) {
    if (requestedAt.atZone(BUSINESS_ZONE).toLocalDate().isBefore(hireDate)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "A correction cannot predate the employee's hire date");
    }
  }

  private void validateNoOverlap(
      UUID employeeId, UUID sessionId, Instant effectiveStart, Instant effectiveEnd) {
    Boolean overlaps =
        jdbc.queryForObject(
            """
            SELECT EXISTS (
              SELECT 1
              FROM attendance_session other
              WHERE other.employee_id = ?
                AND other.id <> ?
                AND other.started_at < COALESCE(CAST(? AS TIMESTAMPTZ), 'infinity'::timestamptz)
                AND COALESCE(other.ended_at, 'infinity'::timestamptz) > ?
            )
            """,
            Boolean.class,
            employeeId,
            sessionId,
            effectiveEnd == null ? null : Timestamp.from(effectiveEnd),
            Timestamp.from(effectiveStart));
    if (Boolean.TRUE.equals(overlaps)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "The corrected attendance session would overlap another session");
    }
  }

  private static void validateTimeOrder(Instant start, Instant end) {
    if (end != null && end.isBefore(start)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Check-out must not be earlier than check-in");
    }
  }

  private static void ensurePending(CorrectionRecord correction) {
    if (correction.status() != CorrectionStatus.PENDING) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Only pending attendance corrections can be reviewed");
    }
  }

  private static void ensureDifferentReviewer(CorrectionRecord correction, Principal reviewer) {
    if (correction.requestedByUserId().equals(reviewer.userId())) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "The requester cannot approve or reject their own correction");
    }
  }

  private static void ensureCorrectionMatchesHeader(
      CorrectionRecord correction, CorrectionHeader header) {
    if (!correction.sessionId().equals(header.sessionId())
        || !correction.employeeId().equals(header.employeeId())) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Attendance correction changed");
    }
  }

  private static String normalizeNote(String note) {
    if (note == null || note.isBlank()) {
      return null;
    }
    String normalized = note.trim();
    if (normalized.length() > 1000) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Review note is too long");
    }
    return normalized;
  }

  private static String correlationId() {
    String value = MDC.get("correlationId");
    if (value == null || value.isBlank() || value.length() > 128) {
      return "internal-" + UUID.randomUUID();
    }
    return value;
  }

  private static void validatePage(int page, int size) {
    if (page < 0 || page > 100000 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    }
  }

  private static AttendanceCorrectionResponse mapCorrection(
      java.sql.ResultSet rs) throws java.sql.SQLException {
    return new AttendanceCorrectionResponse(
        rs.getObject("id", UUID.class),
        rs.getObject("session_id", UUID.class),
        rs.getObject("employee_id", UUID.class),
        CorrectionField.valueOf(rs.getString("field")),
        rs.getTimestamp("before_value").toInstant(),
        rs.getTimestamp("requested_value").toInstant(),
        rs.getString("reason"),
        CorrectionStatus.valueOf(rs.getString("status")),
        rs.getObject("requested_by_user_id", UUID.class),
        rs.getObject("reviewed_by_user_id", UUID.class),
        instant(rs.getTimestamp("created_at")),
        instant(rs.getTimestamp("reviewed_at")),
        rs.getString("review_note"),
        rs.getString("correlation_id"));
  }

  private static CorrectionRecord mapCorrectionRecord(java.sql.ResultSet rs)
      throws java.sql.SQLException {
    return new CorrectionRecord(
        rs.getObject("id", UUID.class),
        rs.getObject("session_id", UUID.class),
        rs.getObject("employee_id", UUID.class),
        CorrectionField.valueOf(rs.getString("field")),
        rs.getTimestamp("before_value").toInstant(),
        rs.getTimestamp("requested_value").toInstant(),
        rs.getString("reason"),
        CorrectionStatus.valueOf(rs.getString("status")),
        rs.getObject("requested_by_user_id", UUID.class),
        rs.getObject("reviewed_by_user_id", UUID.class),
        instant(rs.getTimestamp("reviewed_at")),
        rs.getString("review_note"),
        rs.getString("correlation_id"),
        instant(rs.getTimestamp("created_at")));
  }

  private static Instant instant(Timestamp value) {
    return value == null ? null : value.toInstant();
  }

  private record SessionHeader(UUID sessionId, UUID employeeId) {}

  private record EmployeeRecord(LocalDate hireDate) {}

  private record SessionRecord(
      UUID id,
      UUID employeeId,
      UUID checkInEventId,
      UUID checkOutEventId,
      Instant startedAt,
      Instant endedAt,
      String status) {}

  private record CorrectionHeader(UUID id, UUID sessionId, UUID employeeId) {}

  private record CorrectionRecord(
      UUID id,
      UUID sessionId,
      UUID employeeId,
      CorrectionField field,
      Instant beforeValue,
      Instant requestedValue,
      String reason,
      CorrectionStatus status,
      UUID requestedByUserId,
      UUID reviewedByUserId,
      Instant reviewedAt,
      String reviewNote,
      String correlationId,
      Instant createdAt) {}
}
