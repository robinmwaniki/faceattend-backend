package com.faceattend.modules.attendance;

import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionPage;
import com.faceattend.modules.attendance.AttendanceSessionModels.EmployeeAttendanceSessionPage;
import com.faceattend.modules.attendance.AttendanceSessionModels.EmployeeAttendanceSessionResponse;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionStatus;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionSummaryResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AttendanceSessionQueryService {
  private static final int MAX_PAGE_SIZE = 100;
  private final JdbcTemplate jdbc;

  public AttendanceSessionQueryService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
  @Transactional(readOnly = true)
  public AttendanceSessionPage list(
      LocalDate fromDate,
      LocalDate toDate,
      UUID employeeReference,
      AttendanceSessionStatus status,
      int page,
      int size) {
    validateFilters(fromDate, toDate);
    validatePage(page, size);

    StringBuilder where = new StringBuilder(" WHERE 1 = 1");
    List<Object> arguments = new ArrayList<>();
    if (fromDate != null) {
      where.append(" AND s.work_date >= ?");
      arguments.add(java.sql.Date.valueOf(fromDate));
    }
    if (toDate != null) {
      where.append(" AND s.work_date <= ?");
      arguments.add(java.sql.Date.valueOf(toDate));
    }
    if (employeeReference != null) {
      where.append(" AND s.employee_id = ?");
      arguments.add(employeeReference);
    }
    if (status != null) {
      where.append(" AND s.status = ?");
      arguments.add(status.name());
    }

    Long total =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_session_summary s" + where,
            Long.class,
            arguments.toArray());
    List<Object> pageArguments = new ArrayList<>(arguments);
    pageArguments.add(size);
    pageArguments.add(Math.multiplyExact((long) page, size));
    List<AttendanceSessionSummaryResponse> content =
        jdbc.query(
            """
            SELECT s.id, s.employee_id, e.employee_number, e.first_name, e.last_name,
                   s.check_in_event_id, s.check_out_event_id,
                   s.original_check_in_at, s.original_check_out_at,
                   s.effective_started_at, s.effective_ended_at, s.work_date,
                   s.schedule_status, s.shift_schedule_code, s.scheduled_start_at,
                   s.scheduled_end_at, s.grace_deadline_at, s.grace_period_minutes, s.holiday_name,
                   s.raw_late_minutes, s.late_minutes, s.raw_early_departure_minutes,
                   s.early_departure_minutes, s.check_in_corrected, s.check_out_corrected,
                   s.status, s.worked_seconds
            FROM attendance_session_summary s
            JOIN employee e ON e.id = s.employee_id
            """
                + where
                + " ORDER BY s.work_date DESC, s.effective_started_at DESC, s.id DESC LIMIT ? OFFSET ?",
            (rs, row) ->
                new AttendanceSessionSummaryResponse(
                    rs.getObject("id", UUID.class),
                    rs.getObject("employee_id", UUID.class),
                    rs.getString("employee_number"),
                    rs.getString("first_name"),
                    rs.getString("last_name"),
                    rs.getObject("check_in_event_id", UUID.class),
                    rs.getObject("check_out_event_id", UUID.class),
                    instant(rs.getTimestamp("original_check_in_at")),
                    instant(rs.getTimestamp("original_check_out_at")),
                    instant(rs.getTimestamp("effective_started_at")),
                    instant(rs.getTimestamp("effective_ended_at")),
                    rs.getDate("work_date").toLocalDate(),
                    rs.getString("schedule_status"),
                    rs.getString("shift_schedule_code"),
                    instant(rs.getTimestamp("scheduled_start_at")),
                    instant(rs.getTimestamp("scheduled_end_at")),
                    instant(rs.getTimestamp("grace_deadline_at")),
                    rs.getObject("grace_period_minutes", Integer.class),
                    rs.getString("holiday_name"),
                    rs.getObject("raw_late_minutes", Integer.class),
                    rs.getObject("late_minutes", Integer.class),
                    rs.getObject("raw_early_departure_minutes", Integer.class),
                    rs.getObject("early_departure_minutes", Integer.class),
                    rs.getBoolean("check_in_corrected"),
                    rs.getBoolean("check_out_corrected"),
                    AttendanceSessionStatus.valueOf(rs.getString("status")),
                    rs.getObject("worked_seconds", Long.class)),
            pageArguments.toArray());
    long totalElements = total == null ? 0L : total;
    int totalPages = totalElements == 0 ? 0 : Math.toIntExact((totalElements + size - 1) / size);
    return new AttendanceSessionPage(content, page, size, totalElements, totalPages);
  }


  @PreAuthorize("hasAuthority('ROLE_EMPLOYEE')")
  @Transactional(readOnly = true)
  public EmployeeAttendanceSessionPage listOwn(
      UUID userAccountId,
      LocalDate fromDate,
      LocalDate toDate,
      AttendanceSessionStatus status,
      int page,
      int size) {
    validateFilters(fromDate, toDate);
    validatePage(page, size);

    List<UUID> employeeIds =
        jdbc.queryForList(
            "SELECT id FROM employee WHERE user_account_id = ?",
            UUID.class,
            userAccountId);
    if (employeeIds.isEmpty()) {
      return new EmployeeAttendanceSessionPage(List.of(), page, size, 0L, 0);
    }
    if (employeeIds.size() != 1) {
      throw new IllegalStateException("User account is linked to multiple employee records");
    }

    StringBuilder where = new StringBuilder(" WHERE employee_id = ?");
    List<Object> arguments = new ArrayList<>();
    arguments.add(employeeIds.getFirst());
    if (fromDate != null) {
      where.append(" AND work_date >= ?");
      arguments.add(java.sql.Date.valueOf(fromDate));
    }
    if (toDate != null) {
      where.append(" AND work_date <= ?");
      arguments.add(java.sql.Date.valueOf(toDate));
    }
    if (status != null) {
      where.append(" AND status = ?");
      arguments.add(status.name());
    }

    Long total =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM attendance_session_summary" + where,
            Long.class,
            arguments.toArray());
    List<Object> pageArguments = new ArrayList<>(arguments);
    pageArguments.add(size);
    pageArguments.add(Math.multiplyExact((long) page, size));
    List<EmployeeAttendanceSessionResponse> content =
        jdbc.query(
            """
            SELECT id, work_date, effective_started_at, effective_ended_at,
                   schedule_status, shift_schedule_code, late_minutes,
                   early_departure_minutes, check_in_corrected, check_out_corrected,
                   status, worked_seconds
            FROM attendance_session_summary
            """
                + where
                + " ORDER BY work_date DESC, effective_started_at DESC, id DESC LIMIT ? OFFSET ?",
            (rs, row) ->
                new EmployeeAttendanceSessionResponse(
                    rs.getObject("id", UUID.class),
                    rs.getDate("work_date").toLocalDate(),
                    instant(rs.getTimestamp("effective_started_at")),
                    instant(rs.getTimestamp("effective_ended_at")),
                    rs.getString("schedule_status"),
                    rs.getString("shift_schedule_code"),
                    rs.getObject("late_minutes", Integer.class),
                    rs.getObject("early_departure_minutes", Integer.class),
                    rs.getBoolean("check_in_corrected"),
                    rs.getBoolean("check_out_corrected"),
                    AttendanceSessionStatus.valueOf(rs.getString("status")),
                    rs.getObject("worked_seconds", Long.class)),
            pageArguments.toArray());
    long totalElements = total == null ? 0L : total;
    int totalPages =
        totalElements == 0 ? 0 : Math.toIntExact((totalElements + size - 1) / size);
    return new EmployeeAttendanceSessionPage(content, page, size, totalElements, totalPages);
  }

  private static void validateFilters(LocalDate fromDate, LocalDate toDate) {
    if (fromDate != null && toDate != null) {
      if (fromDate.isAfter(toDate)) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "fromDate must not be after toDate");
      }
      if (ChronoUnit.DAYS.between(fromDate, toDate) > 366) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Attendance session date range cannot exceed 367 days");
      }
    }
  }

  private static void validatePage(int page, int size) {
    if (page < 0 || page > 100000 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    }
  }

  private static Instant instant(Timestamp value) {
    return value == null ? null : value.toInstant();
  }
}
