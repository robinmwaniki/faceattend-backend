package com.faceattend.modules.reporting;

import static com.faceattend.modules.reporting.AttendanceAnalyticsModels.*;

import java.sql.Date;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AttendanceAnalyticsService {
  private static final int MAX_RANGE_DAYS = 366;

  private final JdbcTemplate jdbc;

  public AttendanceAnalyticsService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional(readOnly = true)
  public AttendanceAnalyticsResponse aggregate(
      LocalDate fromDate, LocalDate toDate, AttendanceAnalyticsPeriod period) {
    validateRange(fromDate, toDate);
    if (period == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "period is required");
    }

    List<PeriodAggregate> periods =
        jdbc.query(
            """
            SELECT date_trunc(?, s.work_date::timestamp)::date AS period_start,
                   COUNT(*) AS total_sessions,
                   COUNT(*) FILTER (WHERE s.status = 'CLOSED') AS closed_sessions,
                   COUNT(*) FILTER (WHERE s.status = 'OPEN') AS open_sessions,
                   COUNT(*) FILTER (WHERE s.late_minutes > 0) AS late_sessions,
                   COUNT(*) FILTER (WHERE s.early_departure_minutes > 0) AS early_departure_sessions,
                   COALESCE(SUM(s.worked_seconds), 0)::BIGINT AS worked_seconds
            FROM attendance_session_summary s
            WHERE s.work_date >= ? AND s.work_date <= ?
            GROUP BY period_start
            ORDER BY period_start
            """,
            periodMapper(),
            period.dateTruncUnit(),
            Date.valueOf(fromDate),
            Date.valueOf(toDate));

    List<DepartmentAggregate> departments =
        jdbc.query(
            """
            SELECT date_trunc(?, s.work_date::timestamp)::date AS period_start,
                   d.id AS department_id,
                   d.code AS department_code,
                   COALESCE(d.name, 'Unassigned') AS department_name,
                   COUNT(*) AS total_sessions,
                   COUNT(*) FILTER (WHERE s.status = 'CLOSED') AS closed_sessions,
                   COUNT(*) FILTER (WHERE s.status = 'OPEN') AS open_sessions,
                   COUNT(*) FILTER (WHERE s.late_minutes > 0) AS late_sessions,
                   COUNT(*) FILTER (WHERE s.early_departure_minutes > 0) AS early_departure_sessions,
                   COALESCE(SUM(s.worked_seconds), 0)::BIGINT AS worked_seconds
            FROM attendance_session_summary s
            LEFT JOIN LATERAL (
                SELECT department.id, department.code, department.name
                FROM employee_department_history history
                JOIN department ON department.id = history.department_id
                WHERE history.employee_id = s.employee_id
                  AND history.effective_from <= s.work_date
                  AND (history.effective_to IS NULL OR history.effective_to >= s.work_date)
                ORDER BY history.effective_from DESC, history.created_at DESC, history.id DESC
                LIMIT 1
            ) d ON TRUE
            WHERE s.work_date >= ? AND s.work_date <= ?
            GROUP BY period_start, d.id, d.code, d.name
            ORDER BY period_start, department_name
            """,
            departmentMapper(),
            period.dateTruncUnit(),
            Date.valueOf(fromDate),
            Date.valueOf(toDate));

    return new AttendanceAnalyticsResponse(period, fromDate, toDate, periods, departments);
  }

  private static void validateRange(LocalDate fromDate, LocalDate toDate) {
    if (fromDate == null || toDate == null) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "fromDate and toDate are required");
    }
    if (fromDate.isAfter(toDate)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "fromDate must not be after toDate");
    }
    if (ChronoUnit.DAYS.between(fromDate, toDate) > MAX_RANGE_DAYS) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Analytics date range cannot exceed 367 days");
    }
  }

  private static RowMapper<PeriodAggregate> periodMapper() {
    return (rs, row) ->
        new PeriodAggregate(
            rs.getDate("period_start").toLocalDate(),
            rs.getLong("total_sessions"),
            rs.getLong("closed_sessions"),
            rs.getLong("open_sessions"),
            rs.getLong("late_sessions"),
            rs.getLong("early_departure_sessions"),
            rs.getLong("worked_seconds"));
  }

  private static RowMapper<DepartmentAggregate> departmentMapper() {
    return (rs, row) ->
        new DepartmentAggregate(
            rs.getDate("period_start").toLocalDate(),
            rs.getObject("department_id", UUID.class),
            rs.getString("department_code"),
            rs.getString("department_name"),
            rs.getLong("total_sessions"),
            rs.getLong("closed_sessions"),
            rs.getLong("open_sessions"),
            rs.getLong("late_sessions"),
            rs.getLong("early_departure_sessions"),
            rs.getLong("worked_seconds"));
  }
}
