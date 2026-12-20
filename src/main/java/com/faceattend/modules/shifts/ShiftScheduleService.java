package com.faceattend.modules.shifts;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftSchedulePage;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftScheduleView;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftScheduleWriteRequest;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ShiftScheduleService {
  public static final String BUSINESS_TIME_ZONE = "Africa/Nairobi";
  private static final ZoneId BUSINESS_ZONE = ShiftScheduleCalculator.BUSINESS_ZONE;
  private static final int MAX_PAGE_SIZE = 100;
  private static final String SCHEDULE_SELECT =
      """
      SELECT id, code, name, time_zone, start_time, end_time, working_days_mask,
             grace_period_minutes, active, created_at, updated_at
      FROM shift_schedule
      """;

  private final JdbcTemplate jdbc;
  private final AuditEventService auditEvents;

  public ShiftScheduleService(JdbcTemplate jdbc, AuditEventService auditEvents) {
    this.jdbc = jdbc;
    this.auditEvents = auditEvents;
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public ShiftScheduleView createSchedule(ShiftScheduleWriteRequest request, Principal actor) {
    NormalizedSchedule schedule = normalizeSchedule(request);
    UUID id = UUID.randomUUID();
    try {
      jdbc.update(
          """
          INSERT INTO shift_schedule (
            id, code, code_normalized, name, time_zone, start_time, end_time,
            working_days_mask, grace_period_minutes, created_by_user_id
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
          """,
          id,
          schedule.code(),
          schedule.code(),
          schedule.name(),
          BUSINESS_TIME_ZONE,
          Time.valueOf(schedule.startTime()),
          Time.valueOf(schedule.endTime()),
          schedule.workingDaysMask(),
          schedule.gracePeriodMinutes(),
          actor.userId());
    } catch (DuplicateKeyException exception) {
      throw conflict("A shift schedule with this code already exists");
    }
    auditEvents.record(actor.userId(), "SHIFT_SCHEDULE_CREATED", "SHIFT_SCHEDULE", id, "SUCCESS");
    return findSchedule(id);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional(readOnly = true)
  public ShiftSchedulePage listSchedules(int page, int size, Boolean active) {
    validatePage(page, size);
    String where = active == null ? "" : " WHERE active = ?";
    Object[] filter = active == null ? new Object[0] : new Object[] {active};
    Long total =
        jdbc.queryForObject("SELECT COUNT(*) FROM shift_schedule" + where, Long.class, filter);
    List<Object> parameters = new ArrayList<>();
    if (active != null) {
      parameters.add(active);
    }
    parameters.add(size);
    parameters.add((long) page * size);
    List<ShiftScheduleView> schedules =
        jdbc.query(
            SCHEDULE_SELECT + where + " ORDER BY code_normalized LIMIT ? OFFSET ?",
            (rs, row) -> mapSchedule(rs),
            parameters.toArray());
    long totalElements = total == null ? 0 : total;
    int totalPages = (int) Math.ceil((double) totalElements / size);
    return new ShiftSchedulePage(schedules, totalElements, page, size, totalPages);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional(readOnly = true)
  public ShiftScheduleView getSchedule(UUID scheduleId) {
    return findSchedule(scheduleId);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public ShiftScheduleView updateSchedule(
      UUID scheduleId, ShiftScheduleWriteRequest request, Principal actor) {
    lockSchedule(scheduleId);
    Boolean assigned =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM shift_schedule_assignment WHERE shift_schedule_id = ?)",
            Boolean.class,
            scheduleId);
    if (Boolean.TRUE.equals(assigned)) {
      throw conflict(
          "Assigned schedule definitions are immutable; "
              + "create a new schedule code for revised terms");
    }
    NormalizedSchedule schedule = normalizeSchedule(request);
    try {
      jdbc.update(
          """
          UPDATE shift_schedule
          SET code = ?, code_normalized = ?, name = ?, start_time = ?, end_time = ?,
              working_days_mask = ?, grace_period_minutes = ?, updated_at = CURRENT_TIMESTAMP
          WHERE id = ?
          """,
          schedule.code(),
          schedule.code(),
          schedule.name(),
          Time.valueOf(schedule.startTime()),
          Time.valueOf(schedule.endTime()),
          schedule.workingDaysMask(),
          schedule.gracePeriodMinutes(),
          scheduleId);
    } catch (DuplicateKeyException exception) {
      throw conflict("A shift schedule with this code already exists");
    }
    auditEvents.record(
        actor.userId(), "SHIFT_SCHEDULE_UPDATED", "SHIFT_SCHEDULE", scheduleId, "SUCCESS");
    return findSchedule(scheduleId);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public void deactivateSchedule(UUID scheduleId, Principal actor) {
    lockSchedule(scheduleId);
    Boolean assigned =
        jdbc.queryForObject(
            """
            SELECT EXISTS (
              SELECT 1 FROM shift_schedule_assignment
              WHERE shift_schedule_id = ?
                AND (effective_to IS NULL OR effective_to >= ?)
            )
            """,
            Boolean.class,
            scheduleId,
            Date.valueOf(LocalDate.now(BUSINESS_ZONE)));
    if (Boolean.TRUE.equals(assigned)) {
      throw conflict("Close all current and future assignments before deactivating this schedule");
    }
    jdbc.update(
        "UPDATE shift_schedule SET active = FALSE, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
        scheduleId);
    auditEvents.record(
        actor.userId(), "SHIFT_SCHEDULE_DEACTIVATED", "SHIFT_SCHEDULE", scheduleId, "SUCCESS");
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public void reactivateSchedule(UUID scheduleId, Principal actor) {
    lockSchedule(scheduleId);
    jdbc.update(
        "UPDATE shift_schedule SET active = TRUE, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
        scheduleId);
    auditEvents.record(
        actor.userId(), "SHIFT_SCHEDULE_REACTIVATED", "SHIFT_SCHEDULE", scheduleId, "SUCCESS");
  }

  private ShiftScheduleView findSchedule(UUID scheduleId) {
    return jdbc.query(
            SCHEDULE_SELECT + " WHERE id = ?",
            (rs, row) -> mapSchedule(rs),
            scheduleId)
        .stream()
        .findFirst()
        .orElseThrow(() -> notFound("Shift schedule not found"));
  }

  private ShiftScheduleView lockSchedule(UUID scheduleId) {
    return jdbc.query(
            SCHEDULE_SELECT + " WHERE id = ? FOR UPDATE",
            (rs, row) -> mapSchedule(rs),
            scheduleId)
        .stream()
        .findFirst()
        .orElseThrow(() -> notFound("Shift schedule not found"));
  }

  private NormalizedSchedule normalizeSchedule(ShiftScheduleWriteRequest request) {
    if (request.startTime().equals(request.endTime())) {
      throw badRequest("Shift start and end times must differ; 24-hour shifts are not supported");
    }
    long durationMinutes = ChronoUnit.MINUTES.between(request.startTime(), request.endTime());
    if (durationMinutes <= 0) {
      durationMinutes += 24 * 60;
    }
    if (request.gracePeriodMinutes() > durationMinutes) {
      throw badRequest("Grace period cannot exceed the scheduled shift duration");
    }
    List<Integer> days = request.workingDays().stream().distinct().sorted().toList();
    if (days.size() != request.workingDays().size()) {
      throw badRequest("Working days must not contain duplicates");
    }
    int mask = 0;
    for (int day : days) {
      if (day < 1 || day > 7) {
        throw badRequest("Working days use ISO weekday numbers 1 (Monday) through 7 (Sunday)");
      }
      mask |= 1 << (day - 1);
    }
    return new NormalizedSchedule(
        request.code().trim().toUpperCase(Locale.ROOT),
        request.name().trim(),
        request.startTime(),
        request.endTime(),
        mask,
        request.gracePeriodMinutes());
  }

  private void validatePage(int page, int size) {
    if (page < 0 || page > 100000 || size < 1 || size > MAX_PAGE_SIZE) {
      throw badRequest("Invalid pagination parameters");
    }
  }

  private static List<Integer> workingDaysFromMask(int mask) {
    List<Integer> days = new ArrayList<>();
    for (int day = 1; day <= 7; day++) {
      if ((mask & (1 << (day - 1))) != 0) {
        days.add(day);
      }
    }
    return List.copyOf(days);
  }

  private static ShiftScheduleView mapSchedule(ResultSet rs) throws SQLException {
    LocalTime start = rs.getTime("start_time").toLocalTime();
    LocalTime end = rs.getTime("end_time").toLocalTime();
    return new ShiftScheduleView(
        rs.getObject("id", UUID.class),
        rs.getString("code"),
        rs.getString("name"),
        rs.getString("time_zone"),
        start,
        end,
        workingDaysFromMask(rs.getInt("working_days_mask")),
        rs.getInt("grace_period_minutes"),
        end.isBefore(start),
        rs.getBoolean("active"),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant());
  }

  private static ResponseStatusException badRequest(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  private static ResponseStatusException notFound(String message) {
    return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
  }

  private static ResponseStatusException conflict(String message) {
    return new ResponseStatusException(HttpStatus.CONFLICT, message);
  }

  private record NormalizedSchedule(
      String code,
      String name,
      LocalTime startTime,
      LocalTime endTime,
      int workingDaysMask,
      int gracePeriodMinutes) {}
}
