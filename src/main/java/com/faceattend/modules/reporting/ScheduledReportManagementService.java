package com.faceattend.modules.reporting;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.reporting.ScheduledReportModels.CreateScheduleRequest;
import com.faceattend.modules.reporting.ScheduledReportModels.ScheduleCadence;
import com.faceattend.modules.reporting.ScheduledReportModels.ScheduleView;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class ScheduledReportManagementService {
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");
  private static final String SELECT_COLUMNS =
      """
      SELECT id, name, cadence, report_format, local_time, time_zone, weekly_day,
             monthly_day, recipient_emails::text AS recipient_emails, employee_id,
             active, next_run_at
      FROM attendance_report_schedule
      """;

  private final JdbcTemplate jdbc;
  private final ObjectMapper objectMapper;

  public ScheduledReportManagementService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
  }

  @PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
  @Transactional
  public ScheduleView create(CreateScheduleRequest request, Principal actor) {
    validateRequest(request);
    validateRecipients(request.recipients());
    if (request.employeeReference() != null
        && !Boolean.TRUE.equals(
            jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM employee WHERE id = ?)",
                Boolean.class,
                request.employeeReference()))) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Employee reference is invalid");
    }
    Instant now = Instant.now();
    Instant nextRun = calculateNextRun(request, now);
    UUID id = UUID.randomUUID();
    try {
      jdbc.update(
          """
          INSERT INTO attendance_report_schedule (
            id, name, cadence, report_format, local_time, time_zone, weekly_day,
            monthly_day, recipient_emails, employee_id, active, next_run_at,
            created_by_user_id, updated_by_user_id
          ) VALUES (?, ?, ?, ?, ?, 'Africa/Nairobi', ?, ?, ?::jsonb, ?, TRUE, ?, ?, ?)
          """,
          id,
          request.name().trim(),
          request.cadence().name(),
          request.format().name(),
          java.sql.Time.valueOf(request.localTime()),
          request.weeklyDay(),
          request.monthlyDay(),
          serializeRecipients(request.recipients()),
          request.employeeReference(),
          java.sql.Timestamp.from(nextRun),
          actor.userId(),
          actor.userId());
    } catch (org.springframework.dao.DataIntegrityViolationException exception) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Schedule could not be saved");
    }
    return findById(id);
  }

  @PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
  @Transactional(readOnly = true)
  public List<ScheduleView> list() {
    return jdbc.query(SELECT_COLUMNS + " ORDER BY created_at DESC, id", scheduleRowMapper());
  }

  @PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
  @Transactional
  public void deactivate(UUID scheduleId, Principal actor) {
    int updated =
        jdbc.update(
            """
            UPDATE attendance_report_schedule
            SET active = FALSE, updated_by_user_id = ?, updated_at = CURRENT_TIMESTAMP
            WHERE id = ? AND active = TRUE
            """,
            actor.userId(),
            scheduleId);
    if (updated == 0
        && !Boolean.TRUE.equals(
            jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM attendance_report_schedule WHERE id = ?)",
                Boolean.class,
                scheduleId))) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Schedule not found");
    }
  }

  private ScheduleView findById(UUID id) {
    List<ScheduleView> results =
        jdbc.query(SELECT_COLUMNS + " WHERE id = ?", scheduleRowMapper(), id);
    if (results.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Schedule not found");
    }
    return results.getFirst();
  }

  private RowMapper<ScheduleView> scheduleRowMapper() {
    return (rs, row) -> {
      String[] recipients =
          objectMapper.readValue(rs.getString("recipient_emails"), String[].class);
      return new ScheduleView(
          rs.getObject("id", UUID.class),
          rs.getString("name"),
          ScheduleCadence.valueOf(rs.getString("cadence")),
          ScheduledReportModels.ScheduledReportFormat.valueOf(rs.getString("report_format")),
          rs.getTime("local_time").toLocalTime(),
          rs.getString("time_zone"),
          rs.getObject("weekly_day", Integer.class),
          rs.getObject("monthly_day", Integer.class),
          List.of(recipients),
          rs.getObject("employee_id", UUID.class),
          rs.getBoolean("active"),
          rs.getTimestamp("next_run_at").toInstant());
    };
  }

  private static void validateRequest(CreateScheduleRequest request) {
    if (request == null
        || request.name() == null
        || request.name().isBlank()
        || request.cadence() == null
        || request.format() == null
        || request.localTime() == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Schedule details are required");
    }
    if (request.cadence() == ScheduleCadence.WEEKLY
        && (request.weeklyDay() == null || request.monthlyDay() != null)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Weekly schedules require only weeklyDay (ISO 1-7)");
    }
    if (request.cadence() == ScheduleCadence.MONTHLY
        && (request.monthlyDay() == null || request.weeklyDay() != null)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Monthly schedules require only monthlyDay (1-28)");
    }
    if (request.cadence() == ScheduleCadence.DAILY
        && (request.weeklyDay() != null || request.monthlyDay() != null)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Daily schedules do not accept recurrence day fields");
    }
    if (request.recipients() == null
        || request.recipients().isEmpty()
        || request.recipients().size() > 20
        || request.recipients().stream().anyMatch(value -> value == null || value.isBlank())) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Provide between 1 and 20 valid recipient email addresses");
    }
  }

  static Instant calculateNextRun(CreateScheduleRequest request, Instant now) {
    LocalDate today = now.atZone(BUSINESS_ZONE).toLocalDate();
    LocalDate candidateDate;
    if (request.cadence() == ScheduleCadence.DAILY) {
      candidateDate = today;
    } else if (request.cadence() == ScheduleCadence.WEEKLY) {
      candidateDate =
          today
              .with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
              .plusDays(request.weeklyDay() - 1L);
    } else {
      candidateDate = today.withDayOfMonth(request.monthlyDay());
    }
    LocalDateTime candidate = LocalDateTime.of(candidateDate, request.localTime());
    if (!candidate.atZone(BUSINESS_ZONE).toInstant().isAfter(now)) {
      candidateDate =
          request.cadence() == ScheduleCadence.DAILY
              ? candidateDate.plusDays(1)
              : request.cadence() == ScheduleCadence.WEEKLY
                  ? candidateDate.plusWeeks(1)
                  : candidateDate.plusMonths(1);
      candidate = LocalDateTime.of(candidateDate, request.localTime());
    }
    return candidate.atZone(BUSINESS_ZONE).toInstant();
  }

  private void validateRecipients(List<String> recipients) {
    Set<String> approvedRecipients =
        new HashSet<>(
            jdbc.query(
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
                (rs, row) -> rs.getString(1)));
    Set<String> normalizedRecipients = new HashSet<>();
    for (String recipient : recipients) {
      String normalized = recipient.trim().toLowerCase(Locale.ROOT);
      if (!normalizedRecipients.add(normalized)) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Scheduled report recipients must be unique");
      }
      if (!approvedRecipients.contains(normalized)) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST,
            "Recipients must be active HR Manager or Super Admin account email addresses");
      }
    }
  }

  private String serializeRecipients(List<String> recipients) {
    try {
      return objectMapper.writeValueAsString(
          recipients.stream().map(String::trim).distinct().toList());
    } catch (JacksonException exception) {
      throw new IllegalStateException("Unable to serialize scheduled report recipients", exception);
    }
  }
}
