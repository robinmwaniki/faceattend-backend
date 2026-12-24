package com.faceattend.modules.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.AttendanceCorrectionResponse;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.CorrectionField;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.CorrectionStatus;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.CreateAttendanceCorrectionRequest;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.ReviewAttendanceCorrectionRequest;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionStatus;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class AttendanceCorrectionIntegrationTests {
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:16-alpine");

  @DynamicPropertySource
  static void databaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private JdbcTemplate jdbc;
  @Autowired private AttendanceCorrectionService correctionService;
  @Autowired private AttendanceSessionQueryService sessionQueryService;
  @Autowired private AuditEventService auditEvents;

  private UUID departmentId;
  private UUID employeeId;
  private UUID kioskId;
  private UUID scheduleId;
  private UUID sessionId;
  private UUID checkInEventId;
  private UUID checkOutEventId;
  private UUID requesterId;
  private UUID approverId;
  private Instant originalCheckIn;
  private Instant originalCheckOut;
  private Instant scheduledStart;
  private Instant scheduledEnd;
  private Instant graceDeadline;
  private LocalDate workDate;

  @BeforeEach
  void setUp() {
    departmentId = UUID.randomUUID();
    employeeId = UUID.randomUUID();
    kioskId = UUID.randomUUID();
    scheduleId = UUID.randomUUID();
    sessionId = UUID.randomUUID();
    checkInEventId = UUID.randomUUID();
    checkOutEventId = UUID.randomUUID();
    requesterId = insertUserAccount("correction-requester-" + UUID.randomUUID() + "@example.test");
    approverId = insertUserAccount("correction-approver-" + UUID.randomUUID() + "@example.test");

    workDate = LocalDate.now(BUSINESS_ZONE).minusDays(1);
    LocalDate hireDate = workDate.minusDays(30);
    scheduledStart = workDate.atTime(8, 0).atZone(BUSINESS_ZONE).toInstant();
    scheduledEnd = workDate.atTime(17, 0).atZone(BUSINESS_ZONE).toInstant();
    graceDeadline = scheduledStart.plusSeconds(10 * 60L);
    originalCheckIn = scheduledStart.plusSeconds(30 * 60L);
    originalCheckOut = scheduledEnd.minusSeconds(60 * 60L);

    jdbc.update(
        "INSERT INTO department (id, code, name, active) VALUES (?, ?, ?, TRUE)",
        departmentId,
        "CORR-" + departmentId.toString().substring(0, 8).toUpperCase(),
        "Correction integration " + departmentId.toString().substring(0, 8));
    jdbc.update(
        """
        INSERT INTO employee (
          id, employee_number, employee_number_normalized, first_name, last_name,
          work_email, department_id, hire_date, active, employment_status
        ) VALUES (?, ?, ?, 'Correction', 'Employee', ?, ?, ?, TRUE, 'ACTIVE')
        """,
        employeeId,
        "CORR-" + employeeId.toString().substring(0, 8),
        ("CORR-" + employeeId.toString().substring(0, 8)).toUpperCase(),
        "correction-" + employeeId + "@example.test",
        departmentId,
        Date.valueOf(hireDate));
    jdbc.update(
        """
        INSERT INTO employee_department_history (
          id, employee_id, department_id, effective_from, created_by_user_id
        ) VALUES (?, ?, ?, ?, NULL)
        """,
        UUID.randomUUID(),
        employeeId,
        departmentId,
        Date.valueOf(hireDate));
    jdbc.update(
        """
        INSERT INTO kiosk (id, device_id, name, location, status, activated_at)
        VALUES (?, ?, 'Correction test kiosk', 'Test lobby', 'ACTIVE', CURRENT_TIMESTAMP)
        """,
        kioskId,
        "CORR-KIOSK-" + kioskId.toString().substring(0, 8).toUpperCase());
    String scheduleCode = "CORR-SHIFT-" + scheduleId.toString().substring(0, 8).toUpperCase();
    jdbc.update(
        """
        INSERT INTO shift_schedule (
          id, code, code_normalized, name, time_zone, start_time, end_time,
          working_days_mask, grace_period_minutes, active, created_by_user_id
        ) VALUES (?, ?, ?, 'Correction test shift', 'Africa/Nairobi', ?, ?, 127, 10, TRUE, ?)
        """,
        scheduleId,
        scheduleCode,
        scheduleCode,
        Time.valueOf(LocalTime.of(8, 0)),
        Time.valueOf(LocalTime.of(17, 0)),
        requesterId);

    insertEvent("CHECK_IN", originalCheckIn, checkInEventId);
    insertEvent("CHECK_OUT", originalCheckOut, checkOutEventId);
    jdbc.update(
        """
        INSERT INTO attendance_session (
          id, employee_id, check_in_event_id, check_out_event_id,
          started_at, ended_at, status
        ) VALUES (?, ?, ?, ?, ?, ?, 'CLOSED')
        """,
        sessionId,
        employeeId,
        checkInEventId,
        checkOutEventId,
        Timestamp.from(originalCheckIn),
        Timestamp.from(originalCheckOut));
  }

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void approvedCorrectionUpdatesEffectiveSessionButPreservesOriginalEvents() {
    authenticate(requesterId, "HR_MANAGER");
    Instant correctedCheckIn = scheduledStart.minusSeconds(5 * 60L);
    AttendanceCorrectionResponse pending =
        correctionService.request(
            new CreateAttendanceCorrectionRequest(
                sessionId, CorrectionField.CHECK_IN, correctedCheckIn, "Approved travel exception"),
            principal(requesterId));

    assertThat(pending.status()).isEqualTo(CorrectionStatus.PENDING);
    assertThat(sessionStartedAt()).isEqualTo(originalCheckIn);

    authenticate(approverId, "HR_MANAGER");
    AttendanceCorrectionResponse approved =
        correctionService.approve(
            pending.correctionId(), new ReviewAttendanceCorrectionRequest("Verified with manager"),
            principal(approverId));

    assertThat(approved.status()).isEqualTo(CorrectionStatus.APPROVED);
    assertThat(approved.reviewedByUserReference()).isEqualTo(approverId);
    assertThat(sessionStartedAt()).isEqualTo(correctedCheckIn);
    assertThat(eventTime(checkInEventId)).isEqualTo(originalCheckIn);

    var summary =
        jdbc.queryForMap(
            """
            SELECT late_minutes, raw_late_minutes, early_departure_minutes,
                   raw_early_departure_minutes, check_in_corrected, check_out_corrected
            FROM attendance_session_summary WHERE id = ?
            """,
            sessionId);
    assertThat(summary.get("late_minutes")).isEqualTo(0);
    assertThat(summary.get("raw_late_minutes")).isEqualTo(20);
    assertThat(summary.get("early_departure_minutes")).isEqualTo(60);
    assertThat(summary.get("raw_early_departure_minutes")).isEqualTo(60);
    assertThat(summary.get("check_in_corrected")).isEqualTo(true);
    assertThat(summary.get("check_out_corrected")).isEqualTo(false);

    var sessions =
        sessionQueryService.list(
            workDate, workDate, employeeId, AttendanceSessionStatus.CLOSED, 0, 25);
    assertThat(sessions.totalElements()).isEqualTo(1);
    assertThat(sessions.content().getFirst().lateMinutes()).isZero();
    assertThat(sessions.content().getFirst().rawLateMinutes()).isEqualTo(20);
    assertThat(sessions.content().getFirst().checkInCorrected()).isTrue();

    Integer auditEntries =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE target_id = ?",
            Integer.class,
            pending.correctionId());
    assertThat(auditEntries).isEqualTo(2);
    assertThat(auditEvents.verifyIntegrity().valid()).isTrue();
  }

  @Test
  void requesterCannotApproveTheirOwnCorrection() {
    authenticate(requesterId, "HR_MANAGER");
    AttendanceCorrectionResponse pending =
        correctionService.request(
            new CreateAttendanceCorrectionRequest(
                sessionId,
                CorrectionField.CHECK_IN,
                scheduledStart.plusSeconds(5 * 60L),
                "Correct badge reader time"),
            principal(requesterId));

    assertThatThrownBy(
            () ->
                correctionService.approve(
                    pending.correctionId(),
                    new ReviewAttendanceCorrectionRequest("I approve"),
                    principal(requesterId)))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            error ->
                assertThat(((ResponseStatusException) error).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN));
    assertThat(sessionStartedAt()).isEqualTo(originalCheckIn);
    assertThat(correctionStatus(pending.correctionId())).isEqualTo("PENDING");
  }

  @Test
  void rejectedCorrectionLeavesEffectiveSessionUnchanged() {
    authenticate(requesterId, "HR_MANAGER");
    AttendanceCorrectionResponse pending =
        correctionService.request(
            new CreateAttendanceCorrectionRequest(
                sessionId,
                CorrectionField.CHECK_OUT,
                scheduledEnd.minusSeconds(5 * 60L),
                "Approved appointment departure"),
            principal(requesterId));

    authenticate(approverId, "HR_MANAGER");
    AttendanceCorrectionResponse rejected =
        correctionService.reject(
            pending.correctionId(),
            new ReviewAttendanceCorrectionRequest("Insufficient supporting evidence"),
            principal(approverId));

    assertThat(rejected.status()).isEqualTo(CorrectionStatus.REJECTED);
    assertThat(sessionEndedAt()).isEqualTo(originalCheckOut);
    assertThat(eventTime(checkOutEventId)).isEqualTo(originalCheckOut);
    assertThat(correctionStatus(pending.correctionId())).isEqualTo("REJECTED");
  }

  @Test
  void onlyOnePendingCorrectionCanExistPerSessionField() {
    authenticate(requesterId, "HR_MANAGER");
    AttendanceCorrectionResponse first =
        correctionService.request(
            new CreateAttendanceCorrectionRequest(
                sessionId,
                CorrectionField.CHECK_IN,
                scheduledStart.plusSeconds(5 * 60L),
                "First request"),
            principal(requesterId));
    var pendingPage = correctionService.list(CorrectionStatus.PENDING, 0, 25);
    Long pendingForSessionField =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_correction "
                + "WHERE session_id = ? AND field = 'CHECK_IN' AND status = 'PENDING'",
            Long.class,
            sessionId);
    assertThat(pendingForSessionField).isEqualTo(1L);
    assertThat(pendingPage.content().stream().map(AttendanceCorrectionResponse::correctionId))
        .contains(first.correctionId());
    assertThat(correctionService.get(first.correctionId()).status())
        .isEqualTo(CorrectionStatus.PENDING);

    assertThatThrownBy(
            () ->
                correctionService.request(
                    new CreateAttendanceCorrectionRequest(
                        sessionId,
                        CorrectionField.CHECK_IN,
                        scheduledStart.plusSeconds(2 * 60L),
                        "Second request"),
                    principal(requesterId)))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            error ->
                assertThat(((ResponseStatusException) error).getStatusCode())
                    .isEqualTo(HttpStatus.CONFLICT));
  }

  @Test
  void rejectsCorrectionThatWouldOverlapAnotherAttendanceSession() {
    UUID otherCheckInEventId = UUID.randomUUID();
    UUID otherCheckOutEventId = UUID.randomUUID();
    Instant otherStart = scheduledStart.plusSeconds(15 * 60L);
    Instant otherEnd = scheduledStart.plusSeconds(25 * 60L);
    insertEvent("CHECK_IN", otherStart, otherCheckInEventId);
    insertEvent("CHECK_OUT", otherEnd, otherCheckOutEventId);
    jdbc.update(
        """
        INSERT INTO attendance_session (
          id, employee_id, check_in_event_id, check_out_event_id,
          started_at, ended_at, status
        ) VALUES (?, ?, ?, ?, ?, ?, 'CLOSED')
        """,
        UUID.randomUUID(),
        employeeId,
        otherCheckInEventId,
        otherCheckOutEventId,
        Timestamp.from(otherStart),
        Timestamp.from(otherEnd));

    authenticate(requesterId, "HR_MANAGER");
    assertThatThrownBy(
            () ->
                correctionService.request(
                    new CreateAttendanceCorrectionRequest(
                        sessionId,
                        CorrectionField.CHECK_IN,
                        scheduledStart.plusSeconds(20 * 60L),
                        "Move the check-in into another session"),
                    principal(requesterId)))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            error ->
                assertThat(((ResponseStatusException) error).getStatusCode())
                    .isEqualTo(HttpStatus.CONFLICT));
  }

  @Test
  void rejectsFutureAndCrossBusinessDateCorrections() {
    authenticate(requesterId, "HR_MANAGER");
    assertThatThrownBy(
            () ->
                correctionService.request(
                    new CreateAttendanceCorrectionRequest(
                        sessionId,
                        CorrectionField.CHECK_IN,
                        Instant.now().plusSeconds(60),
                        "Future time"),
                    principal(requesterId)))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            error ->
                assertThat(((ResponseStatusException) error).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST));

    assertThatThrownBy(
            () ->
                correctionService.request(
                    new CreateAttendanceCorrectionRequest(
                        sessionId,
                        CorrectionField.CHECK_IN,
                        originalCheckIn.plusSeconds(24 * 60 * 60L),
                        "Move to another day"),
                    principal(requesterId)))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            error ->
                assertThat(((ResponseStatusException) error).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST));
  }

  @Test
  void checkOutCorrectionRequiresAClosedSession() {
    jdbc.update(
        """
        UPDATE attendance_session
        SET check_out_event_id = NULL, ended_at = NULL, status = 'OPEN'
        WHERE id = ?
        """,
        sessionId);
    authenticate(requesterId, "HR_MANAGER");

    assertThatThrownBy(
            () ->
                correctionService.request(
                    new CreateAttendanceCorrectionRequest(
                        sessionId,
                        CorrectionField.CHECK_OUT,
                        originalCheckOut,
                        "Attempt to correct an open session"),
                    principal(requesterId)))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            error ->
                assertThat(((ResponseStatusException) error).getStatusCode())
                    .isEqualTo(HttpStatus.CONFLICT));
  }

  @Test
  void employeeRoleCannotRequestAttendanceCorrections() {
    authenticate(requesterId, "EMPLOYEE");
    assertThatThrownBy(
            () ->
                correctionService.request(
                    new CreateAttendanceCorrectionRequest(
                        sessionId,
                        CorrectionField.CHECK_IN,
                        scheduledStart.plusSeconds(5 * 60L),
                        "Employee self-service request"),
                    principal(requesterId)))
        .isInstanceOf(AccessDeniedException.class);
  }

  @Test
  void concurrentRequestsForTheSameFieldCreateOnlyOnePendingCorrection() throws Exception {
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    var executor = Executors.newFixedThreadPool(2);
    try {
      var first =
          executor.submit(
              () -> requestConcurrently(ready, start, scheduledStart.plusSeconds(4 * 60L)));
      var second =
          executor.submit(
              () -> requestConcurrently(ready, start, scheduledStart.plusSeconds(3 * 60L)));
      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      List<Integer> results = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
      assertThat(results).containsExactlyInAnyOrder(200, 409);
      Integer pending =
          jdbc.queryForObject(
              "SELECT COUNT(*) FROM attendance_correction "
                  + "WHERE session_id = ? AND field = 'CHECK_IN' AND status = 'PENDING'",
              Integer.class,
              sessionId);
      assertThat(pending).isEqualTo(1);
    } finally {
      executor.shutdownNow();
    }
  }

  private int requestConcurrently(
      CountDownLatch ready, CountDownLatch start, Instant requestedAt) throws Exception {
    authenticate(requesterId, "HR_MANAGER");
    ready.countDown();
    start.await();
    try {
      correctionService.request(
          new CreateAttendanceCorrectionRequest(
              sessionId, CorrectionField.CHECK_IN, requestedAt, "Concurrent correction request"),
          principal(requesterId));
      return 200;
    } catch (ResponseStatusException exception) {
      return exception.getStatusCode().value();
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  private void insertEvent(String action, Instant occurredAt, UUID eventId) {
    UUID challengeId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO attendance_challenge (
          id, kiosk_id, employee_id, action, expires_at, consumed_at, created_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?)
        """,
        challengeId,
        kioskId,
        employeeId,
        action,
        Timestamp.from(occurredAt.plusSeconds(30)),
        Timestamp.from(occurredAt),
        Timestamp.from(occurredAt.minusSeconds(5)));
    jdbc.update(
        """
        INSERT INTO attendance_event (
          id, employee_id, kiosk_id, action, occurred_at, challenge_id, idempotency_key,
          recognition_request_id, recognition_model_version, quality_outcome, match_outcome,
          liveness_outcome, recognition_assertion_hash, correlation_id, work_date,
          schedule_status, shift_schedule_id, shift_schedule_code, scheduled_start_at,
          scheduled_end_at, grace_deadline_at, grace_period_minutes, holiday_name,
          late_minutes, early_departure_minutes
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PASS', 'MATCH', 'PASS', ?, ?, ?, 'SCHEDULED',
                  ?, ?, ?, ?, ?, 10, NULL, ?, ?)
        """,
        eventId,
        employeeId,
        kioskId,
        action,
        Timestamp.from(occurredAt),
        challengeId,
        UUID.randomUUID(),
        UUID.randomUUID(),
        "approved-test-model",
        "a".repeat(64),
        "correction-test-" + UUID.randomUUID(),
        Date.valueOf(workDate),
        scheduleId,
        "CORR-SHIFT-" + scheduleId.toString().substring(0, 8).toUpperCase(),
        Timestamp.from(scheduledStart),
        Timestamp.from(scheduledEnd),
        Timestamp.from(graceDeadline),
        "CHECK_IN".equals(action)
            ? Math.toIntExact(Math.max(0, Duration.between(graceDeadline, occurredAt).toMinutes()))
            : null,
        "CHECK_OUT".equals(action)
            ? Math.toIntExact(Math.max(0, Duration.between(occurredAt, scheduledEnd).toMinutes()))
            : null);
  }

  private UUID insertUserAccount(String email) {
    UUID userId = UUID.randomUUID();
    String username = "correction-" + userId.toString().substring(0, 12);
    jdbc.update(
        """
        INSERT INTO user_account (
          id, username, username_normalized, email, email_normalized, password_hash, status
        ) VALUES (?, ?, ?, ?, ?, 'test-only-password-hash', 'ACTIVE')
        """,
        userId,
        username,
        username.toUpperCase(),
        email,
        email.toLowerCase());
    UUID roleId =
        jdbc.queryForObject("SELECT id FROM role WHERE code = 'HR_MANAGER'", UUID.class);
    jdbc.update("INSERT INTO user_role (user_id, role_id) VALUES (?, ?)", userId, roleId);
    return userId;
  }

  private static Principal principal(UUID userId) {
    return new Principal(userId, "correction-user-" + userId, List.of("HR_MANAGER"));
  }

  private static void authenticate(UUID userId, String role) {
    Principal principal = new Principal(userId, "correction-user-" + userId, List.of(role));
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                principal,
                "n/a",
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
  }

  private Instant sessionStartedAt() {
    return jdbc.queryForObject(
        "SELECT started_at FROM attendance_session WHERE id = ?",
        (rs, row) -> rs.getTimestamp(1).toInstant(),
        sessionId);
  }

  private Instant sessionEndedAt() {
    return jdbc.queryForObject(
        "SELECT ended_at FROM attendance_session WHERE id = ?",
        (rs, row) -> rs.getTimestamp(1).toInstant(),
        sessionId);
  }

  private Instant eventTime(UUID eventId) {
    return jdbc.queryForObject(
        "SELECT occurred_at FROM attendance_event WHERE id = ?",
        (rs, row) -> rs.getTimestamp(1).toInstant(),
        eventId);
  }

  private String correctionStatus(UUID correctionId) {
    return jdbc.queryForObject(
        "SELECT status FROM attendance_correction WHERE id = ?",
        String.class,
        correctionId);
  }
}
