package com.faceattend.modules.notifications;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationOutboxService {
  private final JdbcTemplate jdbc;
  private final ObjectMapper objectMapper;
  private final int maxAttempts;

  public NotificationOutboxService(
      JdbcTemplate jdbc,
      ObjectMapper objectMapper,
      @Value("${faceattend.notifications.max-attempts:5}") int maxAttempts) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
    this.maxAttempts = Math.max(1, Math.min(maxAttempts, 10));
  }

  @Transactional
  public void enqueueAttendanceEvent(
      UUID attendanceEventId,
      UUID employeeId,
      UUID kioskId,
      String action,
      Instant occurredAt) {
    if (!"CHECK_IN".equals(action) && !"CHECK_OUT".equals(action)) {
      throw new IllegalArgumentException("Unsupported attendance notification action");
    }
    List<EmployeeRecipient> recipients =
        jdbc.query(
            """
            SELECT e.first_name, e.last_name,
                   COALESCE(NULLIF(trim(e.work_email), ''), NULLIF(trim(ua.email), '')) AS recipient_email,
                   k.location,
                   COALESCE(employee_preference.email_enabled,
                            user_preference.email_enabled, TRUE) AS email_enabled
            FROM employee e
            JOIN kiosk k ON k.id = ?
            LEFT JOIN user_account ua ON ua.id = e.user_account_id AND ua.status = 'ACTIVE'
            LEFT JOIN notification_preference employee_preference
              ON employee_preference.employee_id = e.id
            LEFT JOIN notification_preference user_preference
              ON user_preference.user_id = e.user_account_id
            WHERE e.id = ?
            """,
            (rs, row) ->
                new EmployeeRecipient(
                    rs.getString("first_name"),
                    rs.getString("last_name"),
                    rs.getString("recipient_email"),
                    rs.getString("location"),
                    rs.getBoolean("email_enabled")),
            kioskId,
            employeeId);
    if (recipients.isEmpty()) {
      return;
    }

    EmployeeRecipient recipient = recipients.getFirst();
    if (!recipient.emailEnabled()
        || recipient.email() == null
        || recipient.email().isBlank()) {
      return;
    }

    String type =
        "CHECK_IN".equals(action)
            ? "ATTENDANCE_CHECKED_IN"
            : "ATTENDANCE_CHECKED_OUT";
    Map<String, Object> payload =
        Map.of(
            "employeeName",
            displayName(recipient.firstName(), recipient.lastName()),
            "action",
            action,
            "occurredAt",
            occurredAt.toString(),
            "kioskLocation",
            displayValue(recipient.kioskLocation(), "registered kiosk"));
    insertOutbox(
        attendanceEventId,
        type,
        recipient.email().trim(),
        "FaceAttend attendance recorded",
        payload);
  }

  @Transactional
  public void enqueueLateArrivalAlert(UUID attendanceEventId, String policyReasonCode) {
    enqueueHrAlert(attendanceEventId, "ATTENDANCE_LATE", policyReasonCode);
  }

  @Transactional
  public void enqueueHrAttendanceAlert(UUID attendanceEventId, String alertReasonCode) {
    enqueueHrAlert(attendanceEventId, "HR_ATTENDANCE_ALERT", alertReasonCode);
  }

  private void enqueueHrAlert(UUID eventId, String type, String reasonCode) {
    if (!"ATTENDANCE_LATE".equals(type) && !"HR_ATTENDANCE_ALERT".equals(type)) {
      throw new IllegalArgumentException("Unsupported HR notification type");
    }
    List<HrAlertDetails> events =
        jdbc.query(
            """
            SELECT e.first_name, e.last_name, e.employee_number,
                   ae.action, ae.occurred_at, k.location, ae.work_date,
                   ae.schedule_status, ae.shift_schedule_code, ae.holiday_name,
                   ae.late_minutes, ae.early_departure_minutes
            FROM attendance_event ae
            JOIN employee e ON e.id = ae.employee_id
            JOIN kiosk k ON k.id = ae.kiosk_id
            WHERE ae.id = ?
            """,
            (rs, row) ->
                new HrAlertDetails(
                    rs.getString("first_name"),
                    rs.getString("last_name"),
                    rs.getString("employee_number"),
                    rs.getString("action"),
                    rs.getTimestamp("occurred_at").toInstant(),
                    rs.getString("location"),
                    rs.getDate("work_date").toLocalDate(),
                    rs.getString("schedule_status"),
                    rs.getString("shift_schedule_code"),
                    rs.getString("holiday_name"),
                    rs.getObject("late_minutes", Integer.class),
                    rs.getObject("early_departure_minutes", Integer.class)),
            eventId);
    if (events.isEmpty()) {
      return;
    }
    HrAlertDetails event = events.getFirst();
    List<String> recipients =
        jdbc.query(
            """
            SELECT DISTINCT ua.email
            FROM user_account ua
            JOIN user_role ur ON ur.user_id = ua.id
            JOIN role r ON r.id = ur.role_id
            LEFT JOIN employee e ON e.user_account_id = ua.id
            LEFT JOIN notification_preference user_preference
              ON user_preference.user_id = ua.id
            LEFT JOIN notification_preference employee_preference
              ON employee_preference.employee_id = e.id
            WHERE r.code IN ('HR_MANAGER', 'SUPER_ADMIN')
              AND ua.status = 'ACTIVE'
              AND ua.email IS NOT NULL
              AND length(trim(ua.email)) > 0
              AND COALESCE(employee_preference.email_enabled,
                           user_preference.email_enabled, TRUE) = TRUE
            """,
            (rs, row) -> rs.getString("email"));
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("employeeName", displayName(event.firstName(), event.lastName()));
    payload.put("employeeNumber", displayValue(event.employeeNumber(), "Not available"));
    payload.put("action", event.action());
    payload.put("occurredAt", event.occurredAt().toString());
    payload.put("kioskLocation", displayValue(event.kioskLocation(), "registered kiosk"));
    payload.put("workDate", event.workDate().toString());
    payload.put("scheduleStatus", event.scheduleStatus());
    if (event.shiftScheduleCode() != null) {
      payload.put("shiftScheduleCode", event.shiftScheduleCode());
    }
    if (event.holidayName() != null) {
      payload.put("holidayName", event.holidayName());
    }
    if (event.lateMinutes() != null) {
      payload.put("lateMinutes", event.lateMinutes());
    }
    if (event.earlyDepartureMinutes() != null) {
      payload.put("earlyDepartureMinutes", event.earlyDepartureMinutes());
    }
    payload.put("alertReason", safeReason(reasonCode));
    for (String recipient : recipients) {
      insertOutbox(
          eventId,
          type,
          recipient.trim(),
          "FaceAttend attendance alert",
          payload);
    }
  }

  private void insertOutbox(
      UUID eventId, String type, String recipient, String subject, Map<String, Object> payload) {
    try {
      jdbc.update(
          """
          INSERT INTO notification_outbox (
            id, attendance_event_id, notification_type, recipient_email, subject, payload, max_attempts
          ) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)
          ON CONFLICT (attendance_event_id, notification_type, recipient_email) DO NOTHING
          """,
          UUID.randomUUID(),
          eventId,
          type,
          recipient,
          subject,
          objectMapper.writeValueAsString(payload),
          maxAttempts);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Unable to serialize notification payload", exception);
    }
  }

  private static String displayName(String firstName, String lastName) {
    return (displayValue(firstName, "Employee") + " " + displayValue(lastName, "")).trim();
  }

  private static String displayValue(String value, String fallback) {
    return value == null || value.isBlank() ? fallback : value.trim();
  }

  private static String safeReason(String reasonCode) {
    if ("LATE_ARRIVAL".equals(reasonCode)) {
      return "Employee checked in after the configured shift grace deadline.";
    }
    if ("EARLY_DEPARTURE".equals(reasonCode)) {
      return "Employee left before the configured shift end.";
    }
    if ("ATTENDANCE_EXCEPTION".equals(reasonCode)) {
      return "Attendance event requires HR review.";
    }
    return "Attendance policy requires HR review.";
  }

  private record EmployeeRecipient(
      String firstName,
      String lastName,
      String email,
      String kioskLocation,
      boolean emailEnabled) {}

  private record HrAlertDetails(
      String firstName,
      String lastName,
      String employeeNumber,
      String action,
      Instant occurredAt,
      String kioskLocation,
      java.time.LocalDate workDate,
      String scheduleStatus,
      String shiftScheduleCode,
      String holidayName,
      Integer lateMinutes,
      Integer earlyDepartureMinutes) {}
}
