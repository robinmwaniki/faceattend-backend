package com.faceattend.modules.reporting;

import static com.faceattend.modules.reporting.AttendanceAnalyticsModels.*;

import java.sql.Date;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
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

    List<PeriodAggregate> sessionPeriods =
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

    List<DepartmentAggregate> sessionDepartments =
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

    List<StaffingPeriod> staffingPeriods =
        jdbc.query(
            staffingPeriodSql(),
            staffingPeriodMapper(),
            Date.valueOf(fromDate),
            Date.valueOf(toDate),
            period.dateTruncUnit());

    List<StaffingDepartment> staffingDepartments =
        jdbc.query(
            staffingDepartmentSql(),
            staffingDepartmentMapper(),
            Date.valueOf(fromDate),
            Date.valueOf(toDate),
            period.dateTruncUnit());

    return new AttendanceAnalyticsResponse(
        period,
        fromDate,
        toDate,
        mergePeriods(sessionPeriods, staffingPeriods),
        mergeDepartments(sessionDepartments, staffingDepartments));
  }

  private static String staffingPeriodSql() {
    return """
        WITH eligible_employee_days AS (
          %s
        )
        SELECT date_trunc(?, work_date::timestamp)::date AS period_start,
               COUNT(*) AS expected_employee_days,
               COUNT(*) FILTER (
                 WHERE EXISTS (
                   SELECT 1 FROM attendance_session_summary s
                   WHERE s.employee_id = eligible_employee_days.employee_id
                     AND s.work_date = eligible_employee_days.work_date
                 )
               ) AS present_employee_days,
               COUNT(*) FILTER (
                 WHERE NOT EXISTS (
                   SELECT 1 FROM attendance_session_summary s
                   WHERE s.employee_id = eligible_employee_days.employee_id
                     AND s.work_date = eligible_employee_days.work_date
                 )
               ) AS absent_employee_days
        FROM eligible_employee_days
        GROUP BY period_start
        ORDER BY period_start
        """
        .formatted(eligibleEmployeeDaysCte());
  }

  private static String staffingDepartmentSql() {
    return """
        WITH eligible_employee_days AS (
          %s
        )
        SELECT date_trunc(?, work_date::timestamp)::date AS period_start,
               department_id,
               department_code,
               COALESCE(department_name, 'Unassigned') AS department_name,
               COUNT(*) AS expected_employee_days,
               COUNT(*) FILTER (
                 WHERE EXISTS (
                   SELECT 1 FROM attendance_session_summary s
                   WHERE s.employee_id = eligible_employee_days.employee_id
                     AND s.work_date = eligible_employee_days.work_date
                 )
               ) AS present_employee_days,
               COUNT(*) FILTER (
                 WHERE NOT EXISTS (
                   SELECT 1 FROM attendance_session_summary s
                   WHERE s.employee_id = eligible_employee_days.employee_id
                     AND s.work_date = eligible_employee_days.work_date
                 )
               ) AS absent_employee_days
        FROM eligible_employee_days
        GROUP BY period_start, department_id, department_code, department_name
        ORDER BY period_start, department_name
        """
        .formatted(eligibleEmployeeDaysCte());
  }

  private static String eligibleEmployeeDaysCte() {
    return """
        SELECT days.work_date,
               employee.id AS employee_id,
               department.id AS department_id,
               department.code AS department_code,
               department.name AS department_name
        FROM generate_series(?::date, ?::date, INTERVAL '1 day') AS days(work_date)
        JOIN employee ON employee.hire_date <= days.work_date
        LEFT JOIN LATERAL (
          SELECT COALESCE(
            (
              SELECT history.new_status
              FROM employee_status_history history
              WHERE history.employee_id = employee.id
                AND history.effective_at < ((days.work_date::date + 1)::timestamp AT TIME ZONE 'Africa/Nairobi')
              ORDER BY history.effective_at DESC, history.created_at DESC, history.id DESC
              LIMIT 1
            ),
            (
              SELECT history.previous_status
              FROM employee_status_history history
              WHERE history.employee_id = employee.id
                AND history.effective_at >= ((days.work_date::date + 1)::timestamp AT TIME ZONE 'Africa/Nairobi')
                AND history.previous_status IS NOT NULL
              ORDER BY history.effective_at, history.created_at, history.id
              LIMIT 1
            ),
            employee.employment_status
          ) AS employment_status
        ) status_history ON TRUE
        LEFT JOIN LATERAL (
          SELECT department.id, department.code, department.name
          FROM employee_department_history history
          JOIN department ON department.id = history.department_id
          WHERE history.employee_id = employee.id
            AND history.effective_from <= days.work_date
            AND (history.effective_to IS NULL OR history.effective_to >= days.work_date)
          ORDER BY history.effective_from DESC, history.created_at DESC, history.id DESC
          LIMIT 1
        ) department ON TRUE
        LEFT JOIN LATERAL (
          SELECT schedule.working_days_mask
          FROM shift_schedule_assignment assignment
          JOIN shift_schedule schedule ON schedule.id = assignment.shift_schedule_id
          WHERE assignment.effective_from <= days.work_date
            AND (assignment.effective_to IS NULL OR assignment.effective_to >= days.work_date)
            AND (
              assignment.employee_id = employee.id
              OR (assignment.employee_id IS NULL AND assignment.department_id = department.id)
            )
          ORDER BY
            CASE WHEN assignment.employee_id = employee.id THEN 0 ELSE 1 END,
            assignment.effective_from DESC,
            assignment.created_at DESC,
            assignment.id DESC
          LIMIT 1
        ) assigned_schedule ON TRUE
        WHERE status_history.employment_status = 'ACTIVE'
          AND assigned_schedule.working_days_mask IS NOT NULL
          AND (
            assigned_schedule.working_days_mask
            & (1 << (EXTRACT(ISODOW FROM days.work_date)::INTEGER - 1))
          ) <> 0
          AND NOT EXISTS (
            SELECT 1
            FROM company_holiday holiday
            WHERE holiday.holiday_date = days.work_date
              AND holiday.active = TRUE
              AND (holiday.department_id IS NULL OR holiday.department_id = department.id)
          )
        """;
  }

  private static List<PeriodAggregate> mergePeriods(
      List<PeriodAggregate> sessions, List<StaffingPeriod> staffing) {
    Map<LocalDate, PeriodAggregate> sessionByPeriod = new HashMap<>();
    for (PeriodAggregate value : sessions) {
      sessionByPeriod.put(value.periodStart(), value);
    }
    Map<LocalDate, StaffingPeriod> staffingByPeriod = new HashMap<>();
    for (StaffingPeriod value : staffing) {
      staffingByPeriod.put(value.periodStart(), value);
    }
    TreeSet<LocalDate> dates = new TreeSet<>();
    dates.addAll(sessionByPeriod.keySet());
    dates.addAll(staffingByPeriod.keySet());
    List<PeriodAggregate> merged = new ArrayList<>();
    for (LocalDate date : dates) {
      PeriodAggregate session = sessionByPeriod.get(date);
      StaffingPeriod staff = staffingByPeriod.get(date);
      merged.add(
          new PeriodAggregate(
              date,
              session == null ? 0 : session.totalSessions(),
              session == null ? 0 : session.closedSessions(),
              session == null ? 0 : session.openSessions(),
              session == null ? 0 : session.lateSessions(),
              session == null ? 0 : session.earlyDepartureSessions(),
              session == null ? 0 : session.workedSeconds(),
              staff == null ? 0 : staff.expectedEmployeeDays(),
              staff == null ? 0 : staff.presentEmployeeDays(),
              staff == null ? 0 : staff.absentEmployeeDays()));
    }
    return List.copyOf(merged);
  }

  private static List<DepartmentAggregate> mergeDepartments(
      List<DepartmentAggregate> sessions, List<StaffingDepartment> staffing) {
    Map<DepartmentKey, DepartmentAggregate> sessionByDepartment = new HashMap<>();
    for (DepartmentAggregate value : sessions) {
      sessionByDepartment.put(
          new DepartmentKey(value.periodStart(), value.departmentReference()), value);
    }
    Map<DepartmentKey, StaffingDepartment> staffingByDepartment = new HashMap<>();
    for (StaffingDepartment value : staffing) {
      staffingByDepartment.put(
          new DepartmentKey(value.periodStart(), value.departmentReference()), value);
    }
    TreeSet<DepartmentKey> keys =
        new TreeSet<>(
            (left, right) -> {
              int dateOrder = left.periodStart().compareTo(right.periodStart());
              if (dateOrder != 0) {
                return dateOrder;
              }
              if (left.departmentReference() == null) {
                return right.departmentReference() == null ? 0 : -1;
              }
              if (right.departmentReference() == null) {
                return 1;
              }
              return left.departmentReference().compareTo(right.departmentReference());
            });
    keys.addAll(sessionByDepartment.keySet());
    keys.addAll(staffingByDepartment.keySet());
    List<DepartmentAggregate> merged = new ArrayList<>();
    for (DepartmentKey key : keys) {
      DepartmentAggregate session = sessionByDepartment.get(key);
      StaffingDepartment staff = staffingByDepartment.get(key);
      merged.add(
          new DepartmentAggregate(
              key.periodStart(),
              key.departmentReference(),
              session != null ? session.departmentCode() : staff.departmentCode(),
              session != null ? session.departmentName() : staff.departmentName(),
              session == null ? 0 : session.totalSessions(),
              session == null ? 0 : session.closedSessions(),
              session == null ? 0 : session.openSessions(),
              session == null ? 0 : session.lateSessions(),
              session == null ? 0 : session.earlyDepartureSessions(),
              session == null ? 0 : session.workedSeconds(),
              staff == null ? 0 : staff.expectedEmployeeDays(),
              staff == null ? 0 : staff.presentEmployeeDays(),
              staff == null ? 0 : staff.absentEmployeeDays()));
    }
    return List.copyOf(merged);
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
            rs.getLong("worked_seconds"),
            0,
            0,
            0);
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
            rs.getLong("worked_seconds"),
            0,
            0,
            0);
  }

  private static RowMapper<StaffingPeriod> staffingPeriodMapper() {
    return (rs, row) ->
        new StaffingPeriod(
            rs.getDate("period_start").toLocalDate(),
            rs.getLong("expected_employee_days"),
            rs.getLong("present_employee_days"),
            rs.getLong("absent_employee_days"));
  }

  private static RowMapper<StaffingDepartment> staffingDepartmentMapper() {
    return (rs, row) ->
        new StaffingDepartment(
            rs.getDate("period_start").toLocalDate(),
            rs.getObject("department_id", UUID.class),
            rs.getString("department_code"),
            rs.getString("department_name"),
            rs.getLong("expected_employee_days"),
            rs.getLong("present_employee_days"),
            rs.getLong("absent_employee_days"));
  }

  private record StaffingPeriod(
      LocalDate periodStart,
      long expectedEmployeeDays,
      long presentEmployeeDays,
      long absentEmployeeDays) {}

  private record StaffingDepartment(
      LocalDate periodStart,
      UUID departmentReference,
      String departmentCode,
      String departmentName,
      long expectedEmployeeDays,
      long presentEmployeeDays,
      long absentEmployeeDays) {}

  private record DepartmentKey(LocalDate periodStart, UUID departmentReference) {}
}
