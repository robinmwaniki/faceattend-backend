package com.faceattend.modules.attendance;

import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.CREDENTIAL_HEADER;
import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.DEVICE_HEADER;
import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.NONCE_HEADER;
import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.SECRET_HEADER;
import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.TIMESTAMP_HEADER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.faceattend.identity.AuthService;
import com.faceattend.modules.notifications.NotificationOutboxService;
import com.faceattend.modules.notifications.NotificationPreferenceService;
import com.faceattend.modules.reporting.AttendanceAnalyticsModels.AttendanceAnalyticsPeriod;
import com.faceattend.modules.reporting.AttendanceAnalyticsService;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.sql.Time;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class AttendanceEventIntegrationTests {
  private static final String CHALLENGE_KEY_ID = "backend-integration-test";
  private static final String RECOGNITION_KEY_ID = "recognition-integration-test";
  private static final String APPROVED_MODEL = "integration-test-model-v1";
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");
  private static final KeyPair CHALLENGE_KEYS = keyPair();
  private static final KeyPair RECOGNITION_KEYS = keyPair();

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_attendance_test")
          .withUsername("faceattend_test")
          .withPassword("test-only-password");

  @DynamicPropertySource
  static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add(
        "faceattend.attendance.challenge.private-key",
        () -> Base64.getEncoder().encodeToString(CHALLENGE_KEYS.getPrivate().getEncoded()));
    registry.add("faceattend.attendance.challenge.key-id", () -> CHALLENGE_KEY_ID);
    registry.add(
        "faceattend.attendance.recognition.public-key",
        () -> Base64.getEncoder().encodeToString(RECOGNITION_KEYS.getPublic().getEncoded()));
    registry.add("faceattend.attendance.recognition.key-id", () -> RECOGNITION_KEY_ID);
    registry.add("faceattend.attendance.recognition.allowed-model-versions", () -> APPROVED_MODEL);
  }

  @Autowired private MockMvc mockMvc;
  @Autowired private AuthService authService;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper mapper;
  @Autowired private NotificationOutboxService notificationOutbox;
  @Autowired private NotificationPreferenceService notificationPreferences;
  @Autowired private AttendanceAnalyticsService attendanceAnalytics;

  private UUID departmentId;
  private UUID employeeId;
  private UUID kioskId;
  private UUID credentialId;
  private String deviceId;
  private String kioskSecret;

  @BeforeEach
  void setUp() throws Exception {
    departmentId = UUID.randomUUID();
    employeeId = UUID.randomUUID();
    kioskId = UUID.randomUUID();
    credentialId = UUID.randomUUID();
    deviceId = "ATTEND-" + kioskId.toString().toUpperCase();
    kioskSecret = "test-kiosk-secret-" + UUID.randomUUID();

    jdbc.update(
        "INSERT INTO department (id, code, name, active) VALUES (?, ?, ?, TRUE)",
        departmentId,
        "ATT-" + departmentId.toString().substring(0, 8).toUpperCase(),
        "Attendance integration");
    jdbc.update(
        """
        INSERT INTO employee (
          id, employee_number, employee_number_normalized, first_name, last_name,
          work_email, department_id, hire_date, active, employment_status
        ) VALUES (?, ?, ?, 'Test', 'Employee', ?, ?, ?, TRUE, 'ACTIVE')
        """,
        employeeId,
        "ATT-" + employeeId.toString().substring(0, 8),
        ("ATT-" + employeeId.toString().substring(0, 8)).toUpperCase(),
        "employee-" + employeeId + "@example.test",
        departmentId,
        java.sql.Date.valueOf(LocalDate.now(BUSINESS_ZONE).minusDays(1)));
    jdbc.update(
        """
        INSERT INTO employee_department_history (
          id, employee_id, department_id, effective_from, created_by_user_id
        ) VALUES (?, ?, ?, ?, NULL)
        """,
        UUID.randomUUID(),
        employeeId,
        departmentId,
        java.sql.Date.valueOf(LocalDate.now(BUSINESS_ZONE).minusDays(1)));
    jdbc.update(
        """
        INSERT INTO kiosk (id, device_id, name, location, status, activated_at)
        VALUES (?, ?, 'Attendance test kiosk', 'Test lobby', 'ACTIVE', CURRENT_TIMESTAMP)
        """,
        kioskId,
        deviceId);
    jdbc.update(
        """
        INSERT INTO kiosk_credential (id, kiosk_id, credential_id, secret_hash)
        VALUES (?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        kioskId,
        credentialId,
        sha256(kioskSecret));
  }

  @Test
  void checkInAndCheckOutAreImmutableAndIdempotent() throws Exception {
    var checkInChallenge = createChallenge("CHECK_IN");
    UUID checkInKey = UUID.randomUUID();
    String checkInAssertion = recognitionAssertion(checkInChallenge.challengeId(), employeeId);
    var checkIn =
        appendEvent(checkInChallenge.challengeId(), checkInKey, checkInAssertion)
            .andExpect(status().isOk())
            .andReturn();
    JsonNode checkInResponse = mapper.readTree(checkIn.getResponse().getContentAsString());
    UUID eventId = UUID.fromString(checkInResponse.path("eventId").asText());
    assertThat(checkInResponse.path("duplicate").asBoolean()).isFalse();
    Integer auditEvents =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE target_id = ? AND correlation_id = ?",
            Integer.class,
            eventId,
            checkInResponse.path("correlationId").asText());
    assertThat(auditEvents).isEqualTo(1);

    var duplicate =
        appendEvent(checkInChallenge.challengeId(), checkInKey, checkInAssertion)
            .andExpect(status().isOk())
            .andReturn();
    assertThat(
            mapper
                .readTree(duplicate.getResponse().getContentAsString())
                .path("duplicate")
                .asBoolean())
        .isTrue();

    Integer eventCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_event WHERE employee_id = ?",
            Integer.class,
            employeeId);
    assertThat(eventCount).isEqualTo(1);
    Integer outboxCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification_outbox WHERE attendance_event_id = ?",
            Integer.class,
            eventId);
    assertThat(outboxCount).isEqualTo(1);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE attendance_event SET action = 'CHECK_OUT' WHERE id = ?", eventId))
        .hasMessageContaining("attendance_event rows are immutable");

    challengeRequest(employeeId, "CHECK_IN").andExpect(status().isConflict());

    var checkOutChallenge = createChallenge("CHECK_OUT");
    UUID checkOutKey = UUID.randomUUID();
    appendEvent(
            checkOutChallenge.challengeId(),
            checkOutKey,
            recognitionAssertion(checkOutChallenge.challengeId(), employeeId))
        .andExpect(status().isOk());

    String sessionStatus =
        jdbc.queryForObject(
            "SELECT status FROM attendance_session WHERE employee_id = ?",
            String.class,
            employeeId);
    assertThat(sessionStatus).isEqualTo("CLOSED");
    eventCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_event WHERE employee_id = ?",
            Integer.class,
            employeeId);
    assertThat(eventCount).isEqualTo(2);
    outboxCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification_outbox WHERE attendance_event_id IN "
                + "(SELECT id FROM attendance_event WHERE employee_id = ?)",
            Integer.class,
            employeeId);
    assertThat(outboxCount).isEqualTo(2);
  }

  @Test
  void invalidSignatureDoesNotConsumeChallengeOrCreateEvent() throws Exception {
    var challenge = createChallenge("CHECK_IN");
    String valid = recognitionAssertion(challenge.challengeId(), employeeId);
    String[] tokenParts = valid.split("\\.");
    tokenParts[2] = (tokenParts[2].startsWith("A") ? "B" : "A") + tokenParts[2].substring(1);
    String tampered = String.join(".", tokenParts);

    appendEvent(challenge.challengeId(), UUID.randomUUID(), tampered)
        .andExpect(status().isUnprocessableEntity());

    Integer events =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_event WHERE employee_id = ?",
            Integer.class,
            employeeId);
    Integer consumed =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_challenge WHERE id = ? AND consumed_at IS NOT NULL",
            Integer.class,
            challenge.challengeId());
    assertThat(events).isZero();
    assertThat(consumed).isZero();
  }

  @Test
  void recognitionAssertionCannotOutliveItsBackendChallenge() throws Exception {
    var challenge = createChallenge("CHECK_IN");
    Instant issuedAt = Instant.now();
    String assertion =
        recognitionAssertion(
            challenge.challengeId(), employeeId, issuedAt, challenge.expiresAt().plusSeconds(1));

    appendEvent(challenge.challengeId(), UUID.randomUUID(), assertion)
        .andExpect(status().isUnprocessableEntity());

    Integer consumed =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_challenge WHERE id = ? AND consumed_at IS NOT NULL",
            Integer.class,
            challenge.challengeId());
    Integer events =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_event WHERE challenge_id = ?",
            Integer.class,
            challenge.challengeId());
    org.junit.jupiter.api.Assertions.assertEquals(0, consumed);
    org.junit.jupiter.api.Assertions.assertEquals(0, events);
  }

  @Test
  void idempotencyKeyCannotBeReusedForAnotherAssertion() throws Exception {
    var challenge = createChallenge("CHECK_IN");
    UUID key = UUID.randomUUID();
    appendEvent(
            challenge.challengeId(), key, recognitionAssertion(challenge.challengeId(), employeeId))
        .andExpect(status().isOk());

    appendEvent(
            challenge.challengeId(), key, recognitionAssertion(challenge.challengeId(), employeeId))
        .andExpect(status().isConflict());
  }

  @Test
  void inactiveEmployeesCannotObtainChallengesAndCheckoutRequiresAnOpenSession() throws Exception {
    jdbc.update(
        """
        UPDATE employee
        SET active = FALSE, employment_status = 'INACTIVE', deactivated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        employeeId);
    challengeRequest(employeeId, "CHECK_IN").andExpect(status().isNotFound());

    UUID otherEmployee = insertActiveEmployee();
    MockHttpServletRequestBuilder request =
        post("/api/v1/kiosk/attendance-challenges")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                mapper.writeValueAsString(
                    Map.of("employeeReference", otherEmployee, "action", "CHECK_OUT")));
    mockMvc.perform(withKioskHeaders(request)).andExpect(status().isConflict());
  }

  @Test
  void challengeCannotBeUsedByAnotherAuthenticatedKiosk() throws Exception {
    var challenge = createChallenge("CHECK_IN");
    UUID otherKiosk = UUID.randomUUID();
    UUID otherCredential = UUID.randomUUID();
    String otherDevice = "OTHER-" + otherKiosk.toString().toUpperCase();
    String otherSecret = "other-secret-" + UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO kiosk (id, device_id, name, location, status, activated_at)
        VALUES (?, ?, 'Other kiosk', 'Other lobby', 'ACTIVE', CURRENT_TIMESTAMP)
        """,
        otherKiosk,
        otherDevice);
    jdbc.update(
        """
        INSERT INTO kiosk_credential (id, kiosk_id, credential_id, secret_hash)
        VALUES (?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        otherKiosk,
        otherCredential,
        sha256(otherSecret));

    MockHttpServletRequestBuilder request =
        post("/api/v1/kiosk/attendance-events")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                mapper.writeValueAsString(
                    Map.of(
                        "challengeId",
                        challenge.challengeId(),
                        "idempotencyKey",
                        UUID.randomUUID(),
                        "recognitionAssertion",
                        recognitionAssertion(challenge.challengeId(), employeeId))));
    mockMvc
        .perform(withKioskHeaders(request, otherDevice, otherCredential, otherSecret))
        .andExpect(status().isForbidden());
  }

  @Test
  void optedOutEmployeesDoNotReceiveAttendanceEmail() throws Exception {
    UUID userId =
        insertUserAccount("employee-user-" + UUID.randomUUID() + "@example.test", "EMPLOYEE");
    jdbc.update("UPDATE employee SET user_account_id = ? WHERE id = ?", userId, employeeId);
    assertThat(notificationPreferences.emailEnabled(userId)).isTrue();
    notificationPreferences.setEmailEnabled(userId, false);
    assertThat(notificationPreferences.emailEnabled(userId)).isFalse();

    var challenge = createChallenge("CHECK_IN");
    appendEvent(
            challenge.challengeId(),
            UUID.randomUUID(),
            recognitionAssertion(challenge.challengeId(), employeeId))
        .andExpect(status().isOk());

    Integer outboxCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification_outbox WHERE attendance_event_id IN "
                + "(SELECT id FROM attendance_event WHERE employee_id = ?)",
            Integer.class,
            employeeId);
    assertThat(outboxCount).isZero();
  }

  @Test
  void scheduledCheckInAndCheckOutPersistLateAndEarlyMinutesFromOneShiftSnapshot()
      throws Exception {
    UUID scheduleActor =
        insertUserAccount("schedule-hr-" + UUID.randomUUID() + "@example.test", "HR_MANAGER");
    LocalDate today = LocalDate.now(BUSINESS_ZONE);
    LocalTime localNow = LocalTime.now(BUSINESS_ZONE);
    LocalDate workDate = localNow.isBefore(LocalTime.of(0, 20)) ? today.minusDays(1) : today;
    LocalTime shiftStart = localNow.minusMinutes(20);
    LocalTime shiftEnd = localNow.plusHours(4);
    UUID scheduleId = UUID.randomUUID();
    String scheduleCode = "ATT-" + scheduleId.toString().substring(0, 8).toUpperCase();

    jdbc.update(
        """
        INSERT INTO shift_schedule (
          id, code, code_normalized, name, time_zone, start_time, end_time,
          working_days_mask, grace_period_minutes, active, created_by_user_id
        ) VALUES (?, ?, ?, 'Attendance policy test', 'Africa/Nairobi', ?, ?, 127, 5, TRUE, ?)
        """,
        scheduleId,
        scheduleCode,
        scheduleCode,
        Time.valueOf(shiftStart),
        Time.valueOf(shiftEnd),
        scheduleActor);
    jdbc.update(
        """
        INSERT INTO shift_schedule_assignment (
          id, shift_schedule_id, employee_id, department_id,
          effective_from, effective_to, created_by_user_id
        ) VALUES (?, ?, NULL, ?, ?, NULL, ?)
        """,
        UUID.randomUUID(),
        scheduleId,
        departmentId,
        java.sql.Date.valueOf(workDate),
        scheduleActor);

    var checkInChallenge = createChallenge("CHECK_IN");
    var checkInResult =
        appendEvent(
                checkInChallenge.challengeId(),
                UUID.randomUUID(),
                recognitionAssertion(checkInChallenge.challengeId(), employeeId))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode checkIn = mapper.readTree(checkInResult.getResponse().getContentAsString());

    assertThat(checkIn.path("scheduleStatus").asText()).isEqualTo("SCHEDULED");
    assertThat(checkIn.path("shiftScheduleCode").asText()).isEqualTo(scheduleCode);
    assertThat(checkIn.path("workDate").asText()).isEqualTo(workDate.toString());
    assertThat(checkIn.path("lateMinutes").asInt()).isGreaterThan(0);
    assertThat(checkIn.path("earlyDepartureMinutes").asInt(-1)).isEqualTo(-1);

    UUID overrideScheduleId = UUID.randomUUID();
    String overrideScheduleCode =
        "OVR-" + overrideScheduleId.toString().substring(0, 8).toUpperCase();
    jdbc.update(
        """
        INSERT INTO shift_schedule (
          id, code, code_normalized, name, time_zone, start_time, end_time,
          working_days_mask, grace_period_minutes, active, created_by_user_id
        ) VALUES (?, ?, ?, 'Post-check-in override', 'Africa/Nairobi', ?, ?, 127, 5, TRUE, ?)
        """,
        overrideScheduleId,
        overrideScheduleCode,
        overrideScheduleCode,
        Time.valueOf(shiftStart),
        Time.valueOf(localNow.plusMinutes(2)),
        scheduleActor);
    jdbc.update(
        """
        INSERT INTO shift_schedule_assignment (
          id, shift_schedule_id, employee_id, department_id,
          effective_from, effective_to, created_by_user_id
        ) VALUES (?, ?, ?, NULL, ?, NULL, ?)
        """,
        UUID.randomUUID(),
        overrideScheduleId,
        employeeId,
        java.sql.Date.valueOf(workDate),
        scheduleActor);

    var checkOutChallenge = createChallenge("CHECK_OUT");
    var checkOutResult =
        appendEvent(
                checkOutChallenge.challengeId(),
                UUID.randomUUID(),
                recognitionAssertion(checkOutChallenge.challengeId(), employeeId))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode checkOut = mapper.readTree(checkOutResult.getResponse().getContentAsString());

    assertThat(checkOut.path("scheduleStatus").asText()).isEqualTo("SCHEDULED");
    assertThat(checkOut.path("shiftScheduleCode").asText()).isEqualTo(scheduleCode);
    assertThat(checkOut.path("workDate").asText()).isEqualTo(workDate.toString());
    assertThat(checkOut.path("earlyDepartureMinutes").asInt()).isGreaterThan(0);
    assertThat(checkOut.path("lateMinutes").asInt(-1)).isEqualTo(-1);
    assertThat(checkOut.path("earlyDepartureMinutes").asInt()).isGreaterThan(100);

    var summary =
        jdbc.queryForMap(
            "SELECT work_date, schedule_status, late_minutes, early_departure_minutes "
                + "FROM attendance_session_summary WHERE employee_id = ?",
            employeeId);
    assertThat(((java.sql.Date) summary.get("work_date")).toLocalDate()).isEqualTo(workDate);
    assertThat(summary.get("schedule_status")).isEqualTo("SCHEDULED");
    assertThat(summary.get("late_minutes")).isEqualTo(checkIn.path("lateMinutes").asInt());
    assertThat(summary.get("early_departure_minutes"))
        .isEqualTo(checkOut.path("earlyDepartureMinutes").asInt());

    Integer lateAlerts =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification_outbox "
                + "WHERE attendance_event_id = ? AND notification_type = 'ATTENDANCE_LATE'",
            Integer.class,
            UUID.fromString(checkIn.path("eventId").asText()));
    Integer earlyAlerts =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification_outbox "
                + "WHERE attendance_event_id = ? AND notification_type = 'HR_ATTENDANCE_ALERT'",
            Integer.class,
            UUID.fromString(checkOut.path("eventId").asText()));
    assertThat(lateAlerts).isEqualTo(1);
    assertThat(earlyAlerts).isEqualTo(1);
    String earlyAlertPayload =
        jdbc.queryForObject(
            "SELECT payload::text FROM notification_outbox "
                + "WHERE attendance_event_id = ? AND notification_type = 'HR_ATTENDANCE_ALERT'",
            String.class,
            UUID.fromString(checkOut.path("eventId").asText()));
    assertThat(earlyAlertPayload)
        .contains("earlyDepartureMinutes", "Employee left before the configured shift end.");
  }

  @Test
  void holidayCheckInDoesNotCreateLateMinutesOrLateAlert() throws Exception {
    UUID actor =
        insertUserAccount("holiday-hr-" + UUID.randomUUID() + "@example.test", "HR_MANAGER");
    LocalTime localNow = LocalTime.now(BUSINESS_ZONE);
    LocalDate workDate = LocalDate.now(BUSINESS_ZONE);
    createEmployeeSchedule(
        actor,
        "HOL-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
        workDate,
        localNow.minusMinutes(20),
        localNow.plusHours(4),
        127,
        5);
    jdbc.update(
        """
        INSERT INTO company_holiday (
          id, holiday_date, name, department_id, active, created_by_user_id
        ) VALUES (?, ?, 'Attendance test holiday', NULL, TRUE, ?)
        """,
        UUID.randomUUID(),
        java.sql.Date.valueOf(workDate),
        actor);

    var challenge = createChallenge("CHECK_IN");
    var result =
        appendEvent(
                challenge.challengeId(),
                UUID.randomUUID(),
                recognitionAssertion(challenge.challengeId(), employeeId))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode event = mapper.readTree(result.getResponse().getContentAsString());

    assertThat(event.path("scheduleStatus").asText()).isEqualTo("HOLIDAY");
    assertThat(event.path("holidayName").asText()).isEqualTo("Attendance test holiday");
    assertThat(event.path("lateMinutes").asInt(-1)).isEqualTo(-1);
    Integer lateAlerts =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification_outbox "
                + "WHERE attendance_event_id = ? AND notification_type = 'ATTENDANCE_LATE'",
            Integer.class,
            UUID.fromString(event.path("eventId").asText()));
    assertThat(lateAlerts).isZero();
  }

  @Test
  void nonWorkingDayCheckInDoesNotCreatePunctualityMetrics() throws Exception {
    UUID actor =
        insertUserAccount("nonwork-hr-" + UUID.randomUUID() + "@example.test", "HR_MANAGER");
    LocalTime localNow = LocalTime.now(BUSINESS_ZONE);
    LocalDate workDate = LocalDate.now(BUSINESS_ZONE);
    int workingDaysMask = 127 & ~(1 << (workDate.getDayOfWeek().getValue() - 1));
    createEmployeeSchedule(
        actor,
        "OFF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
        workDate,
        localNow.minusMinutes(20),
        localNow.plusHours(4),
        workingDaysMask,
        5);

    var challenge = createChallenge("CHECK_IN");
    var result =
        appendEvent(
                challenge.challengeId(),
                UUID.randomUUID(),
                recognitionAssertion(challenge.challengeId(), employeeId))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode event = mapper.readTree(result.getResponse().getContentAsString());

    assertThat(event.path("scheduleStatus").asText()).isEqualTo("NON_WORKING_DAY");
    assertThat(event.path("lateMinutes").asInt(-1)).isEqualTo(-1);
  }

  @Test
  void policyDrivenLateArrivalAlertsAreQueuedOnlyForActiveHrRecipients() throws Exception {
    UUID hrUserId = insertUserAccount("hr-" + UUID.randomUUID() + "@example.test", "HR_MANAGER");
    UUID disabledHrUserId =
        insertUserAccount("disabled-hr-" + UUID.randomUUID() + "@example.test", "HR_MANAGER");
    jdbc.update("UPDATE user_account SET status = 'DISABLED' WHERE id = ?", disabledHrUserId);
    var challenge = createChallenge("CHECK_IN");
    var result =
        appendEvent(
                challenge.challengeId(),
                UUID.randomUUID(),
                recognitionAssertion(challenge.challengeId(), employeeId))
            .andExpect(status().isOk())
            .andReturn();
    UUID eventId =
        UUID.fromString(
            mapper.readTree(result.getResponse().getContentAsString()).path("eventId").asText());

    notificationOutbox.enqueueLateArrivalAlert(eventId, "LATE_ARRIVAL");

    Integer hrNotifications =
        jdbc.queryForObject(
            """
            SELECT COUNT(*)
            FROM notification_outbox
            WHERE attendance_event_id = ?
              AND notification_type = 'ATTENDANCE_LATE'
              AND recipient_email = (SELECT email FROM user_account WHERE id = ?)
            """,
            Integer.class,
            eventId,
            hrUserId);
    assertThat(hrNotifications).isEqualTo(1);
    Integer disabledHrNotifications =
        jdbc.queryForObject(
            """
            SELECT COUNT(*)
            FROM notification_outbox
            WHERE attendance_event_id = ?
              AND notification_type = 'ATTENDANCE_LATE'
              AND recipient_email = (SELECT email FROM user_account WHERE id = ?)
            """,
            Integer.class,
            eventId,
            disabledHrUserId);
    assertThat(disabledHrNotifications).isZero();
    String payload =
        jdbc.queryForObject(
            "SELECT payload::text FROM notification_outbox "
                + "WHERE attendance_event_id = ? AND notification_type = 'ATTENDANCE_LATE' "
                + "AND recipient_email = (SELECT email FROM user_account WHERE id = ?)",
            String.class,
            eventId,
            hrUserId);
    assertThat(payload)
        .contains("employeeName", "Employee checked in after the configured shift grace deadline.")
        .doesNotContain("recognitionAssertion", "faceImage", "embedding", "matchScore");
  }

  private UUID createEmployeeSchedule(
      UUID actor,
      String code,
      LocalDate workDate,
      LocalTime start,
      LocalTime end,
      int workingDaysMask,
      int gracePeriodMinutes) {
    UUID scheduleId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO shift_schedule (
          id, code, code_normalized, name, time_zone, start_time, end_time,
          working_days_mask, grace_period_minutes, active, created_by_user_id
        ) VALUES (?, ?, ?, 'Attendance policy fixture', 'Africa/Nairobi', ?, ?, ?, ?, TRUE, ?)
        """,
        scheduleId,
        code,
        code.trim().toUpperCase(java.util.Locale.ROOT),
        Time.valueOf(start),
        Time.valueOf(end),
        workingDaysMask,
        gracePeriodMinutes,
        actor);
    jdbc.update(
        """
        INSERT INTO shift_schedule_assignment (
          id, shift_schedule_id, employee_id, department_id,
          effective_from, effective_to, created_by_user_id
        ) VALUES (?, ?, ?, NULL, ?, NULL, ?)
        """,
        UUID.randomUUID(),
        scheduleId,
        employeeId,
        java.sql.Date.valueOf(workDate),
        actor);
    return scheduleId;
  }

  private UUID insertUserAccount(String email, String roleCode) {
    UUID userId = UUID.randomUUID();
    String username = "test-" + userId.toString().substring(0, 12);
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
    UUID roleId = jdbc.queryForObject("SELECT id FROM role WHERE code = ?", UUID.class, roleCode);
    jdbc.update("INSERT INTO user_role (user_id, role_id) VALUES (?, ?)", userId, roleId);
    return userId;
  }

  @Test
  void concurrentCheckInsFromDifferentKiosksCreateOnlyOneOpenSession() throws Exception {
    UUID secondKioskId = UUID.randomUUID();
    UUID secondCredentialId = UUID.randomUUID();
    String secondDeviceId = "ATTEND-" + secondKioskId.toString().toUpperCase();
    String secondSecret = "test-kiosk-secret-" + UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO kiosk (id, device_id, name, location, status, activated_at)
        VALUES (?, ?, 'Second attendance kiosk', 'Test lobby two', 'ACTIVE', CURRENT_TIMESTAMP)
        """,
        secondKioskId,
        secondDeviceId);
    jdbc.update(
        """
        INSERT INTO kiosk_credential (id, kiosk_id, credential_id, secret_hash)
        VALUES (?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        secondKioskId,
        secondCredentialId,
        sha256(secondSecret));

    Challenge firstChallenge = createChallenge("CHECK_IN");
    MockHttpServletRequestBuilder secondChallengeRequest =
        post("/api/v1/kiosk/attendance-challenges")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                mapper.writeValueAsString(
                    Map.of("employeeReference", employeeId, "action", "CHECK_IN")));
    var secondChallengeResult =
        mockMvc
            .perform(
                withKioskHeaders(
                    secondChallengeRequest, secondDeviceId, secondCredentialId, secondSecret))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode secondChallengeJson =
        mapper.readTree(secondChallengeResult.getResponse().getContentAsString());
    Challenge secondChallenge =
        new Challenge(
            UUID.fromString(secondChallengeJson.path("challengeId").asText()),
            secondChallengeJson.path("challengeToken").asText(),
            Instant.parse(secondChallengeJson.path("expiresAt").asText()));

    String firstAssertion = recognitionAssertion(firstChallenge.challengeId(), employeeId);
    String secondAssertion = recognitionAssertion(secondChallenge.challengeId(), employeeId);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> first =
          executor.submit(
              () -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException(
                      "Timed out waiting to start first attendance request");
                }
                return appendEvent(firstChallenge.challengeId(), UUID.randomUUID(), firstAssertion)
                    .andReturn()
                    .getResponse()
                    .getStatus();
              });
      Future<Integer> second =
          executor.submit(
              () -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException(
                      "Timed out waiting to start second attendance request");
                }
                MockHttpServletRequestBuilder request =
                    post("/api/v1/kiosk/attendance-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            mapper.writeValueAsString(
                                Map.of(
                                    "challengeId", secondChallenge.challengeId(),
                                    "idempotencyKey", UUID.randomUUID(),
                                    "recognitionAssertion", secondAssertion)));
                return mockMvc
                    .perform(
                        withKioskHeaders(request, secondDeviceId, secondCredentialId, secondSecret))
                    .andReturn()
                    .getResponse()
                    .getStatus();
              });

      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      int firstStatus = first.get(20, TimeUnit.SECONDS);
      int secondStatus = second.get(20, TimeUnit.SECONDS);
      assertThat(firstStatus).isIn(200, 409);
      assertThat(secondStatus).isIn(200, 409);
      assertThat(firstStatus).isNotEqualTo(secondStatus);
    } finally {
      executor.shutdownNow();
    }

    Integer eventCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_event WHERE employee_id = ?",
            Integer.class,
            employeeId);
    Integer openSessions =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_session WHERE employee_id = ? AND status = 'OPEN'",
            Integer.class,
            employeeId);
    assertThat(eventCount).isEqualTo(1);
    assertThat(openSessions).isEqualTo(1);
  }

  @Test
  void suspendedKioskCannotSubmitAnOutstandingAttendanceChallenge() throws Exception {
    var challenge = createChallenge("CHECK_IN");
    UUID idempotencyKey = UUID.randomUUID();
    String assertion = recognitionAssertion(challenge.challengeId(), employeeId);

    jdbc.update(
        "UPDATE kiosk SET status = 'SUSPENDED', suspended_at = CURRENT_TIMESTAMP WHERE id = ?",
        kioskId);

    appendEvent(challenge.challengeId(), idempotencyKey, assertion)
        .andExpect(status().isUnauthorized());

    Integer eventCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_event WHERE employee_id = ?",
            Integer.class,
            employeeId);
    Integer consumedChallengeCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_challenge WHERE id = ? AND consumed_at IS NOT NULL",
            Integer.class,
            challenge.challengeId());

    assertThat(eventCount).isZero();
    assertThat(consumedChallengeCount).isZero();
  }

  @Test
  void revokedKioskCannotSubmitAnOutstandingAttendanceChallenge() throws Exception {
    var challenge = createChallenge("CHECK_IN");
    UUID idempotencyKey = UUID.randomUUID();
    String assertion = recognitionAssertion(challenge.challengeId(), employeeId);

    jdbc.update(
        "UPDATE kiosk SET status = 'REVOKED', revoked_at = CURRENT_TIMESTAMP WHERE id = ?",
        kioskId);

    appendEvent(challenge.challengeId(), idempotencyKey, assertion)
        .andExpect(status().isUnauthorized());

    Integer eventCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_event WHERE employee_id = ?",
            Integer.class,
            employeeId);
    Integer consumedChallengeCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_challenge WHERE id = ? AND consumed_at IS NOT NULL",
            Integer.class,
            challenge.challengeId());

    assertThat(eventCount).isZero();
    assertThat(consumedChallengeCount).isZero();
  }

  @Test
  void concurrentCheckOutsFromDifferentKiosksCloseOnlyOneOpenSession() throws Exception {
    Challenge checkInChallenge = createChallenge("CHECK_IN");
    String checkInAssertion = recognitionAssertion(checkInChallenge.challengeId(), employeeId);
    appendEvent(checkInChallenge.challengeId(), UUID.randomUUID(), checkInAssertion)
        .andExpect(status().isOk());

    UUID secondKioskId = UUID.randomUUID();
    UUID secondCredentialId = UUID.randomUUID();
    String secondDeviceId = "ATTEND-" + secondKioskId.toString().toUpperCase();
    String secondSecret = "test-kiosk-secret-" + UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO kiosk (id, device_id, name, location, status, activated_at)
        VALUES (?, ?, 'Second checkout kiosk', 'Test lobby two', 'ACTIVE', CURRENT_TIMESTAMP)
        """,
        secondKioskId,
        secondDeviceId);
    jdbc.update(
        """
        INSERT INTO kiosk_credential (id, kiosk_id, credential_id, secret_hash)
        VALUES (?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        secondKioskId,
        secondCredentialId,
        sha256(secondSecret));

    Challenge firstChallenge = createChallenge("CHECK_OUT");
    MockHttpServletRequestBuilder secondChallengeRequest =
        post("/api/v1/kiosk/attendance-challenges")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                mapper.writeValueAsString(
                    Map.of("employeeReference", employeeId, "action", "CHECK_OUT")));
    var secondChallengeResult =
        mockMvc
            .perform(
                withKioskHeaders(
                    secondChallengeRequest, secondDeviceId, secondCredentialId, secondSecret))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode secondChallengeJson =
        mapper.readTree(secondChallengeResult.getResponse().getContentAsString());
    Challenge secondChallenge =
        new Challenge(
            UUID.fromString(secondChallengeJson.path("challengeId").asText()),
            secondChallengeJson.path("challengeToken").asText(),
            Instant.parse(secondChallengeJson.path("expiresAt").asText()));

    String firstAssertion = recognitionAssertion(firstChallenge.challengeId(), employeeId);
    String secondAssertion = recognitionAssertion(secondChallenge.challengeId(), employeeId);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> first =
          executor.submit(
              () -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException(
                      "Timed out waiting to start first checkout request");
                }
                return appendEvent(firstChallenge.challengeId(), UUID.randomUUID(), firstAssertion)
                    .andReturn()
                    .getResponse()
                    .getStatus();
              });
      Future<Integer> second =
          executor.submit(
              () -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException(
                      "Timed out waiting to start second checkout request");
                }
                MockHttpServletRequestBuilder request =
                    post("/api/v1/kiosk/attendance-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            mapper.writeValueAsString(
                                Map.of(
                                    "challengeId", secondChallenge.challengeId(),
                                    "idempotencyKey", UUID.randomUUID(),
                                    "recognitionAssertion", secondAssertion)));
                return mockMvc
                    .perform(
                        withKioskHeaders(request, secondDeviceId, secondCredentialId, secondSecret))
                    .andReturn()
                    .getResponse()
                    .getStatus();
              });

      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      int firstStatus = first.get(20, TimeUnit.SECONDS);
      int secondStatus = second.get(20, TimeUnit.SECONDS);
      assertThat(firstStatus).isIn(200, 409);
      assertThat(secondStatus).isIn(200, 409);
      assertThat(firstStatus).isNotEqualTo(secondStatus);
    } finally {
      executor.shutdownNow();
    }

    Integer checkOutEvents =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_event WHERE employee_id = ? AND action = 'CHECK_OUT'",
            Integer.class,
            employeeId);
    Integer closedSessions =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_session WHERE employee_id = ? AND status = 'CLOSED' AND check_out_event_id IS NOT NULL",
            Integer.class,
            employeeId);
    assertThat(checkOutEvents).isEqualTo(1);
    assertThat(closedSessions).isEqualTo(1);
  }

  @Test
  void staffingAnalyticsCountsScheduledAbsenceOnFutureBusinessDate() {
    LocalDate workDate = LocalDate.now(BUSINESS_ZONE).plusDays(1);
    createEmployeeShiftAssignment(workDate);

    var result =
        attendanceAnalytics.aggregate(workDate, workDate, AttendanceAnalyticsPeriod.DAILY);

    assertThat(result.periods()).hasSize(1);
    assertThat(result.periods().getFirst().expectedEmployeeDays()).isEqualTo(1);
    assertThat(result.periods().getFirst().presentEmployeeDays()).isZero();
    assertThat(result.periods().getFirst().absentEmployeeDays()).isEqualTo(1);
    assertThat(result.periods().getFirst().totalSessions()).isZero();

    assertThat(result.departments()).hasSize(1);
    assertThat(result.departments().getFirst().departmentReference()).isEqualTo(departmentId);
    assertThat(result.departments().getFirst().expectedEmployeeDays()).isEqualTo(1);
    assertThat(result.departments().getFirst().absentEmployeeDays()).isEqualTo(1);
  }

  @Test
  void analyticsAggregatesRecordedSessionsByBusinessDateAndHistoricalDepartment()
      throws Exception {
    Challenge challenge = createChallenge("CHECK_IN");
    appendEvent(
            challenge.challengeId(),
            UUID.randomUUID(),
            recognitionAssertion(challenge.challengeId(), employeeId))
        .andExpect(status().isOk());

    LocalDate workDate = LocalDate.now(BUSINESS_ZONE);
    var result =
        attendanceAnalytics.aggregate(workDate, workDate, AttendanceAnalyticsPeriod.DAILY);

    Long totalSessions =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_session_summary WHERE work_date = ?",
            Long.class,
            java.sql.Date.valueOf(workDate));
    Long openSessions =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_session_summary WHERE work_date = ? AND status = 'OPEN'",
            Long.class,
            java.sql.Date.valueOf(workDate));
    Long closedSessions =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_session_summary WHERE work_date = ? AND status = 'CLOSED'",
            Long.class,
            java.sql.Date.valueOf(workDate));
    Long departmentSessions =
        jdbc.queryForObject(
            """
            SELECT COUNT(*)
            FROM attendance_session_summary session
            WHERE session.work_date = ?
              AND EXISTS (
                SELECT 1 FROM employee_department_history history
                WHERE history.employee_id = session.employee_id
                  AND history.department_id = ?
                  AND history.effective_from <= session.work_date
                  AND (history.effective_to IS NULL OR history.effective_to >= session.work_date)
              )
            """,
            Long.class,
            java.sql.Date.valueOf(workDate),
            departmentId);

    assertThat(result.periods()).hasSize(1);
    assertThat(result.periods().getFirst().periodStart()).isEqualTo(workDate);
    assertThat(result.periods().getFirst().totalSessions()).isEqualTo(totalSessions);
    assertThat(result.periods().getFirst().openSessions()).isEqualTo(openSessions);
    assertThat(result.periods().getFirst().closedSessions()).isEqualTo(closedSessions);

    var departmentAggregate =
        result.departments().stream()
            .filter(item -> departmentId.equals(item.departmentReference()))
            .findFirst()
            .orElseThrow();
    assertThat(departmentAggregate.departmentName()).isEqualTo("Attendance integration");
    assertThat(departmentAggregate.totalSessions()).isEqualTo(departmentSessions);
  }

  private void createEmployeeShiftAssignment(LocalDate effectiveFrom) {
    UUID actorId = UUID.randomUUID();
    String username = "analytics-operator-" + actorId;
    jdbc.update(
        """
        INSERT INTO user_account (
          id, username, username_normalized, password_hash, status, failed_login_attempts
        ) VALUES (?, ?, ?, 'test-only-password-hash', 'ACTIVE', 0)
        """,
        actorId,
        username,
        username);

    UUID scheduleId = UUID.randomUUID();
    String scheduleCode = "ANALYTICS-" + scheduleId.toString().substring(0, 8).toUpperCase();
    jdbc.update(
        """
        INSERT INTO shift_schedule (
          id, code, code_normalized, name, time_zone, start_time, end_time,
          working_days_mask, grace_period_minutes, created_by_user_id
        ) VALUES (?, ?, ?, 'Analytics test shift', 'Africa/Nairobi',
                  TIME '09:00', TIME '17:00', 127, 0, ?)
        """,
        scheduleId,
        scheduleCode,
        scheduleCode,
        actorId);
    jdbc.update(
        """
        INSERT INTO shift_schedule_assignment (
          id, shift_schedule_id, employee_id, department_id,
          effective_from, effective_to, created_by_user_id
        ) VALUES (?, ?, ?, NULL, ?, NULL, ?)
        """,
        UUID.randomUUID(),
        scheduleId,
        employeeId,
        java.sql.Date.valueOf(effectiveFrom),
        actorId);
  }

  @Test
  void analyticsEndpointRejectsUnauthenticatedRequests() throws Exception {
    LocalDate workDate = LocalDate.now(BUSINESS_ZONE);
    mockMvc
        .perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                    "/api/v1/admin/attendance-analytics")
                .param("fromDate", workDate.toString())
                .param("toDate", workDate.toString()))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void analyticsEndpointAllowsHrAndRejectsEmployeeRole() throws Exception {
    String password = "Strong-test-password-123!";
    String hrUsername = insertAnalyticsLoginAccount("HR_MANAGER", password);
    String employeeUsername = insertAnalyticsLoginAccount("EMPLOYEE", password);
    String hrToken = authService.login(hrUsername, password).accessToken();
    String employeeToken = authService.login(employeeUsername, password).accessToken();
    LocalDate workDate = LocalDate.now(BUSINESS_ZONE);

    mockMvc
        .perform(
            get("/api/v1/admin/attendance-analytics")
                .header("Authorization", "Bearer " + hrToken)
                .param("fromDate", workDate.toString())
                .param("toDate", workDate.toString()))
        .andExpect(status().isOk());

    mockMvc
        .perform(
            get("/api/v1/admin/attendance-analytics")
                .header("Authorization", "Bearer " + employeeToken)
                .param("fromDate", workDate.toString())
                .param("toDate", workDate.toString()))
        .andExpect(status().isForbidden());
  }

  private String insertAnalyticsLoginAccount(String roleCode, String password) {
    UUID userId = UUID.randomUUID();
    String username = "analytics-" + userId.toString().substring(0, 12);
    String email = username + "@example.test";
    jdbc.update(
        """
        INSERT INTO user_account (
          id, username, username_normalized, email, email_normalized,
          password_hash, status, failed_login_attempts
        ) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)
        """,
        userId,
        username,
        username.toUpperCase(),
        email,
        email.toLowerCase(),
        passwordEncoder.encode(password));
    UUID roleId = jdbc.queryForObject("SELECT id FROM role WHERE code = ?", UUID.class, roleCode);
    jdbc.update("INSERT INTO user_role (user_id, role_id) VALUES (?, ?)", userId, roleId);
    return username;
  }

  private Challenge createChallenge(String action) throws Exception {
    var result = challengeRequest(employeeId, action).andExpect(status().isOk()).andReturn();
    JsonNode response = mapper.readTree(result.getResponse().getContentAsString());
    return new Challenge(
        UUID.fromString(response.path("challengeId").asText()),
        response.path("challengeToken").asText(),
        Instant.parse(response.path("expiresAt").asText()));
  }

  private org.springframework.test.web.servlet.ResultActions challengeRequest(
      UUID employeeReference, String action) throws Exception {
    MockHttpServletRequestBuilder request =
        post("/api/v1/kiosk/attendance-challenges")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                mapper.writeValueAsString(
                    Map.of("employeeReference", employeeReference, "action", action)));
    return mockMvc.perform(withKioskHeaders(request));
  }

  private org.springframework.test.web.servlet.ResultActions appendEvent(
      UUID challengeId, UUID idempotencyKey, String assertion) throws Exception {
    MockHttpServletRequestBuilder request =
        post("/api/v1/kiosk/attendance-events")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                mapper.writeValueAsString(
                    Map.of(
                        "challengeId", challengeId,
                        "idempotencyKey", idempotencyKey,
                        "recognitionAssertion", assertion)));
    return mockMvc.perform(withKioskHeaders(request));
  }

  private MockHttpServletRequestBuilder withKioskHeaders(MockHttpServletRequestBuilder request) {
    return withKioskHeaders(request, deviceId, credentialId, kioskSecret);
  }

  private MockHttpServletRequestBuilder withKioskHeaders(
      MockHttpServletRequestBuilder request,
      String requestDeviceId,
      UUID requestCredentialId,
      String requestSecret) {
    return request
        .header(DEVICE_HEADER, requestDeviceId)
        .header(CREDENTIAL_HEADER, requestCredentialId.toString())
        .header(SECRET_HEADER, requestSecret)
        .header(TIMESTAMP_HEADER, Instant.now().toString())
        .header(NONCE_HEADER, UUID.randomUUID().toString());
  }

  private UUID insertActiveEmployee() {
    UUID id = UUID.randomUUID();
    String number = "ATT-" + id.toString().substring(0, 8);
    jdbc.update(
        """
        INSERT INTO employee (
          id, employee_number, employee_number_normalized, first_name, last_name,
          department_id, hire_date, active, employment_status
        ) VALUES (?, ?, ?, 'Other', 'Employee', ?, CURRENT_DATE, TRUE, 'ACTIVE')
        """,
        id,
        number,
        number.toUpperCase(),
        departmentId);
    return id;
  }

  private String recognitionAssertion(UUID challengeId, UUID employeeReference) throws Exception {
    Instant issuedAt = Instant.now();
    return recognitionAssertion(challengeId, employeeReference, issuedAt, issuedAt.plusSeconds(20));
  }

  private String recognitionAssertion(
      UUID challengeId, UUID employeeReference, Instant issuedAt, Instant expiresAt)
      throws Exception {
    Map<String, Object> payload =
        Map.of(
            "contractVersion",
            "1",
            "requestId",
            UUID.randomUUID().toString(),
            "challengeId",
            challengeId.toString(),
            "employeeReference",
            employeeReference.toString(),
            "modelVersion",
            APPROVED_MODEL,
            "quality",
            "PASS",
            "match",
            "MATCH",
            "liveness",
            "PASS",
            "issuedAt",
            issuedAt.toString(),
            "expiresAt",
            expiresAt.toString());
    String header =
        mapper.writeValueAsString(Map.of("alg", "EdDSA", "typ", "JWT", "kid", RECOGNITION_KEY_ID));
    String encodedHeader = encode(header.getBytes(StandardCharsets.UTF_8));
    String encodedPayload = encode(mapper.writeValueAsBytes(payload));
    String input = encodedHeader + "." + encodedPayload;
    Signature signer = Signature.getInstance("Ed25519");
    signer.initSign(RECOGNITION_KEYS.getPrivate());
    signer.update(input.getBytes(StandardCharsets.US_ASCII));
    return input + "." + encode(signer.sign());
  }

  private record Challenge(UUID challengeId, String challengeToken, Instant expiresAt) {}

  private static KeyPair keyPair() {
    try {
      return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    } catch (Exception exception) {
      throw new ExceptionInInitializerError(exception);
    }
  }

  private static String encode(byte[] value) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
  }

  private static String sha256(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }
  }
}
