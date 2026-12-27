package com.faceattend.modules.shifts;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.shifts.ShiftScheduleModels.ResolvedShiftView;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftAssignmentCloseRequest;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftAssignmentView;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftAssignmentWriteRequest;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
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
public class ShiftAssignmentService {
  public static final String BUSINESS_TIME_ZONE = "Africa/Nairobi";
  private static final ZoneId BUSINESS_ZONE = ShiftScheduleCalculator.BUSINESS_ZONE;
  private static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 31);
  private static final String ASSIGNMENT_SELECT =
      """
      SELECT a.id, a.shift_schedule_id, s.code AS schedule_code, a.employee_id,
             a.department_id, a.effective_from, a.effective_to,
             a.created_at, a.updated_at
      FROM shift_schedule_assignment a
      JOIN shift_schedule s ON s.id = a.shift_schedule_id
      """;

  private final JdbcTemplate jdbc;
  private final AuditEventService auditEvents;

  public ShiftAssignmentService(JdbcTemplate jdbc, AuditEventService auditEvents) {
    this.jdbc = jdbc;
    this.auditEvents = auditEvents;
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public ShiftAssignmentView createAssignment(
      ShiftAssignmentWriteRequest request, Principal actor) {
    NormalizedAssignment assignment = normalizeAssignment(request);
    validateScheduleActive(assignment.shiftScheduleId());
    lockAssignmentTarget(
        assignment.employeeId(), assignment.departmentId(), assignment.effectiveFrom());
    if (hasOverlappingAssignment(
        assignment.employeeId(),
        assignment.departmentId(),
        assignment.effectiveFrom(),
        assignment.effectiveTo(),
        null)) {
      throw conflict("An assignment already covers part of this effective date range");
    }
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO shift_schedule_assignment (
          id, shift_schedule_id, employee_id, department_id, effective_from,
          effective_to, created_by_user_id
        ) VALUES (?, ?, ?, ?, ?, ?, ?)
        """,
        id,
        assignment.shiftScheduleId(),
        assignment.employeeId(),
        assignment.departmentId(),
        Date.valueOf(assignment.effectiveFrom()),
        assignment.effectiveTo() == null ? null : Date.valueOf(assignment.effectiveTo()),
        actor.userId());
    auditEvents.record(
        actor.userId(), "SHIFT_ASSIGNMENT_CREATED", "SHIFT_ASSIGNMENT", id, "SUCCESS");
    return findAssignment(id);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional(readOnly = true)
  public List<ShiftAssignmentView> listAssignments(UUID employeeId, UUID departmentId) {
    if (employeeId != null && departmentId != null) {
      throw badRequest("Filter by employeeId or departmentId, not both");
    }
    String where = "";
    Object[] parameters = new Object[0];
    if (employeeId != null) {
      where = " WHERE a.employee_id = ?";
      parameters = new Object[] {employeeId};
    } else if (departmentId != null) {
      where = " WHERE a.department_id = ?";
      parameters = new Object[] {departmentId};
    }
    return jdbc.query(
        ASSIGNMENT_SELECT + where + " ORDER BY a.effective_from DESC, a.created_at DESC",
        (rs, row) -> mapAssignment(rs),
        parameters);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public ShiftAssignmentView closeAssignment(
      UUID assignmentId, ShiftAssignmentCloseRequest request, Principal actor) {
    AssignmentRecord current = lockAssignment(assignmentId);
    LocalDate today = LocalDate.now(BUSINESS_ZONE);
    if (request.effectiveTo().isBefore(today)
        || request.effectiveTo().isBefore(current.effectiveFrom())
        || (current.effectiveTo() != null
            && request.effectiveTo().isAfter(current.effectiveTo()))) {
      throw badRequest(
          "An assignment can only be closed on or after today and within its current range");
    }
    if (current.effectiveTo() != null && current.effectiveTo().equals(request.effectiveTo())) {
      return findAssignment(assignmentId);
    }
    jdbc.update(
        """
        UPDATE shift_schedule_assignment
        SET effective_to = ?, updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        Date.valueOf(request.effectiveTo()),
        assignmentId);
    auditEvents.record(
        actor.userId(), "SHIFT_ASSIGNMENT_CLOSED", "SHIFT_ASSIGNMENT", assignmentId, "SUCCESS");
    return findAssignment(assignmentId);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional(readOnly = true)
  public ResolvedShiftView resolve(UUID employeeId, LocalDate workDate) {
    EmployeeScheduleContext employee = findEmployeeContext(employeeId, workDate);
    boolean beforeHireDate = workDate.isBefore(employee.hireDate());
    UUID departmentId = beforeHireDate ? null : employee.departmentId();
    AssignmentSchedule assignment =
        beforeHireDate ? null : findEffectiveAssignment(employeeId, departmentId, workDate);
    String holidayName = findHolidayName(workDate, departmentId);
    boolean holiday = holidayName != null;

    if (assignment == null) {
      return new ResolvedShiftView(
          employeeId,
          workDate,
          BUSINESS_TIME_ZONE,
          holiday,
          holidayName,
          false,
          false,
          false,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          0,
          false);
    }

    boolean workingDay =
        ShiftScheduleCalculator.isWorkingDay(assignment.workingDaysMask(), workDate.getDayOfWeek());
    boolean scheduled = workingDay && !holiday;
    if (!scheduled) {
      return new ResolvedShiftView(
          employeeId,
          workDate,
          BUSINESS_TIME_ZONE,
          holiday,
          holidayName,
          true,
          workingDay,
          false,
          assignment.scheduleId(),
          assignment.scheduleCode(),
          assignment.startTime(),
          assignment.endTime(),
          null,
          null,
          null,
          assignment.gracePeriodMinutes(),
          assignment.endTime().isBefore(assignment.startTime()));
    }

    ShiftScheduleCalculator.ShiftWindow window =
        ShiftScheduleCalculator.calculate(
            workDate,
            assignment.startTime(),
            assignment.endTime(),
            assignment.gracePeriodMinutes());
    return new ResolvedShiftView(
        employeeId,
        workDate,
        BUSINESS_TIME_ZONE,
        false,
        null,
        true,
        true,
        true,
        assignment.scheduleId(),
        assignment.scheduleCode(),
        assignment.startTime(),
        assignment.endTime(),
        window.startAt(),
        window.endAt(),
        window.graceDeadline(),
        assignment.gracePeriodMinutes(),
        window.overnight());
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional(readOnly = true)
  public ResolvedShiftView resolveForInstant(UUID employeeId, Instant instant) {
    return resolveForInstantInternal(employeeId, instant);
  }

  /**
   * Internal domain-service entry point for trusted attendance processing. This method is
   * deliberately not exposed by a controller; the kiosk-facing API continues to authorize through
   * kiosk authentication and challenge binding.
   */
  @PreAuthorize("hasAuthority('ROLE_KIOSK')")
  @Transactional(readOnly = true)
  public ResolvedShiftView resolveForAttendance(UUID employeeId, Instant instant) {
    return resolveForInstantInternal(employeeId, instant);
  }

  private ResolvedShiftView resolveForInstantInternal(UUID employeeId, Instant instant) {
    if (instant == null) {
      throw badRequest("An instant is required");
    }
    LocalDate localDate = instant.atZone(BUSINESS_ZONE).toLocalDate();
    ResolvedShiftView previousDay = resolve(employeeId, localDate.minusDays(1));
    if (previousDay.scheduled()
        && previousDay.overnight()
        && !instant.isBefore(previousDay.startAt())
        && instant.isBefore(previousDay.endAt())) {
      return previousDay;
    }
    return resolve(employeeId, localDate);
  }

  private ShiftAssignmentView findAssignment(UUID assignmentId) {
    return jdbc
        .query(ASSIGNMENT_SELECT + " WHERE a.id = ?", (rs, row) -> mapAssignment(rs), assignmentId)
        .stream()
        .findFirst()
        .orElseThrow(() -> notFound("Shift assignment not found"));
  }

  private AssignmentRecord lockAssignment(UUID assignmentId) {
    return jdbc
        .query(
            """
            SELECT id, shift_schedule_id, employee_id, department_id, effective_from, effective_to
            FROM shift_schedule_assignment WHERE id = ? FOR UPDATE
            """,
            (rs, row) ->
                new AssignmentRecord(
                    rs.getObject("id", UUID.class),
                    rs.getObject("shift_schedule_id", UUID.class),
                    rs.getObject("employee_id", UUID.class),
                    rs.getObject("department_id", UUID.class),
                    rs.getDate("effective_from").toLocalDate(),
                    rs.getDate("effective_to") == null
                        ? null
                        : rs.getDate("effective_to").toLocalDate()),
            assignmentId)
        .stream()
        .findFirst()
        .orElseThrow(() -> notFound("Shift assignment not found"));
  }

  private void validateScheduleActive(UUID scheduleId) {
    List<Boolean> active =
        jdbc.query(
            "SELECT active FROM shift_schedule WHERE id = ? FOR KEY SHARE",
            (rs, row) -> rs.getBoolean("active"),
            scheduleId);
    if (active.isEmpty()) {
      throw notFound("Shift schedule not found");
    }
    if (!active.getFirst()) {
      throw conflict("Inactive schedules cannot be assigned");
    }
  }

  private void lockAssignmentTarget(UUID employeeId, UUID departmentId, LocalDate effectiveFrom) {
    if (employeeId != null) {
      List<EmployeeAssignmentTarget> targets =
          jdbc.query(
              """
              SELECT active AND employment_status = 'ACTIVE' AS eligible, hire_date
              FROM employee WHERE id = ? FOR UPDATE
              """,
              (rs, row) ->
                  new EmployeeAssignmentTarget(
                      rs.getBoolean("eligible"), rs.getDate("hire_date").toLocalDate()),
              employeeId);
      if (targets.isEmpty()) {
        throw notFound("Employee not found");
      }
      EmployeeAssignmentTarget target = targets.getFirst();
      if (!target.eligible()) {
        throw conflict("Only active employees can receive a shift assignment");
      }
      if (effectiveFrom.isBefore(target.hireDate())) {
        throw badRequest("An employee shift assignment cannot start before the employee hire date");
      }
      return;
    }

    List<Boolean> active =
        jdbc.query(
            "SELECT active FROM department WHERE id = ? FOR UPDATE",
            (rs, row) -> rs.getBoolean("active"),
            departmentId);
    if (active.isEmpty()) {
      throw notFound("Department not found");
    }
    if (!active.getFirst()) {
      throw conflict("Only active departments can receive a shift assignment");
    }
  }

  private boolean hasOverlappingAssignment(
      UUID employeeId,
      UUID departmentId,
      LocalDate effectiveFrom,
      LocalDate effectiveTo,
      UUID excludeAssignmentId) {
    String targetColumn = employeeId != null ? "employee_id" : "department_id";
    UUID targetId = employeeId != null ? employeeId : departmentId;
    String sql =
        "SELECT EXISTS (SELECT 1 FROM shift_schedule_assignment WHERE "
            + targetColumn
            + " = ? AND effective_from <= ? AND COALESCE(effective_to, DATE '9999-12-31') >= ?";
    List<Object> parameters =
        new ArrayList<>(
            List.of(targetId, effectiveTo == null ? MAX_DATE : effectiveTo, effectiveFrom));
    if (excludeAssignmentId != null) {
      sql += " AND id <> ?";
      parameters.add(excludeAssignmentId);
    }
    sql += ")";
    return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, parameters.toArray()));
  }

  private EmployeeScheduleContext findEmployeeContext(UUID employeeId, LocalDate workDate) {
    List<EmployeeScheduleContext> historicalDepartment =
        jdbc.query(
            """
            SELECT h.department_id, e.hire_date
            FROM employee_department_history h
            JOIN employee e ON e.id = h.employee_id
            WHERE h.employee_id = ? AND h.effective_from <= ?
              AND (h.effective_to IS NULL OR h.effective_to >= ?)
            ORDER BY h.effective_from DESC
            LIMIT 1
            """,
            (rs, row) ->
                new EmployeeScheduleContext(
                    rs.getObject("department_id", UUID.class),
                    rs.getDate("hire_date").toLocalDate()),
            employeeId,
            Date.valueOf(workDate),
            Date.valueOf(workDate));
    if (!historicalDepartment.isEmpty()) {
      return historicalDepartment.getFirst();
    }
    return jdbc
        .query(
            "SELECT hire_date FROM employee WHERE id = ?",
            (rs, row) -> new EmployeeScheduleContext(null, rs.getDate("hire_date").toLocalDate()),
            employeeId)
        .stream()
        .findFirst()
        .orElseThrow(() -> notFound("Employee not found"));
  }

  private AssignmentSchedule findEffectiveAssignment(
      UUID employeeId, UUID departmentId, LocalDate workDate) {
    List<AssignmentSchedule> employeeAssignment =
        jdbc.query(
            """
            SELECT a.shift_schedule_id, s.code, s.start_time, s.end_time,
                   s.working_days_mask, s.grace_period_minutes
            FROM shift_schedule_assignment a
            JOIN shift_schedule s ON s.id = a.shift_schedule_id
            WHERE a.employee_id = ? AND a.effective_from <= ?
              AND (a.effective_to IS NULL OR a.effective_to >= ?)
            ORDER BY a.effective_from DESC
            LIMIT 1
            """,
            this::mapAssignmentSchedule,
            employeeId,
            Date.valueOf(workDate),
            Date.valueOf(workDate));
    if (!employeeAssignment.isEmpty()) {
      return employeeAssignment.getFirst();
    }
    return jdbc
        .query(
            """
            SELECT a.shift_schedule_id, s.code, s.start_time, s.end_time,
                   s.working_days_mask, s.grace_period_minutes
            FROM shift_schedule_assignment a
            JOIN shift_schedule s ON s.id = a.shift_schedule_id
            WHERE a.department_id = ? AND a.effective_from <= ?
              AND (a.effective_to IS NULL OR a.effective_to >= ?)
            ORDER BY a.effective_from DESC
            LIMIT 1
            """,
            this::mapAssignmentSchedule,
            departmentId,
            Date.valueOf(workDate),
            Date.valueOf(workDate))
        .stream()
        .findFirst()
        .orElse(null);
  }

  private AssignmentSchedule mapAssignmentSchedule(ResultSet rs, int row) throws SQLException {
    return new AssignmentSchedule(
        rs.getObject("shift_schedule_id", UUID.class),
        rs.getString("code"),
        rs.getTime("start_time").toLocalTime(),
        rs.getTime("end_time").toLocalTime(),
        rs.getInt("working_days_mask"),
        rs.getInt("grace_period_minutes"));
  }

  private String findHolidayName(LocalDate workDate, UUID departmentId) {
    return jdbc
        .query(
            """
            SELECT name FROM company_holiday
            WHERE holiday_date = ? AND active = TRUE
              AND (department_id IS NULL OR department_id = ?)
            ORDER BY (department_id IS NULL) ASC
            LIMIT 1
            """,
            (rs, row) -> rs.getString("name"),
            Date.valueOf(workDate),
            departmentId)
        .stream()
        .findFirst()
        .orElse(null);
  }

  private NormalizedAssignment normalizeAssignment(ShiftAssignmentWriteRequest request) {
    if (request.effectiveFrom().isBefore(LocalDate.now(BUSINESS_ZONE))) {
      throw badRequest("New assignments must start today or on a future business date");
    }
    if ((request.employeeId() == null) == (request.departmentId() == null)) {
      throw badRequest("Specify exactly one employeeId or departmentId");
    }
    if (request.effectiveTo() != null && request.effectiveTo().isBefore(request.effectiveFrom())) {
      throw badRequest("effectiveTo cannot be before effectiveFrom");
    }
    return new NormalizedAssignment(
        request.shiftScheduleId(),
        request.employeeId(),
        request.departmentId(),
        request.effectiveFrom(),
        request.effectiveTo());
  }

  private static ShiftAssignmentView mapAssignment(ResultSet rs) throws SQLException {
    return new ShiftAssignmentView(
        rs.getObject("id", UUID.class),
        rs.getObject("shift_schedule_id", UUID.class),
        rs.getString("schedule_code"),
        rs.getObject("employee_id", UUID.class),
        rs.getObject("department_id", UUID.class),
        rs.getDate("effective_from").toLocalDate(),
        rs.getDate("effective_to") == null ? null : rs.getDate("effective_to").toLocalDate(),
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

  private record NormalizedAssignment(
      UUID shiftScheduleId,
      UUID employeeId,
      UUID departmentId,
      LocalDate effectiveFrom,
      LocalDate effectiveTo) {}

  private record EmployeeScheduleContext(UUID departmentId, LocalDate hireDate) {}

  private record EmployeeAssignmentTarget(boolean eligible, LocalDate hireDate) {}

  private record AssignmentRecord(
      UUID id,
      UUID shiftScheduleId,
      UUID employeeId,
      UUID departmentId,
      LocalDate effectiveFrom,
      LocalDate effectiveTo) {}

  private record AssignmentSchedule(
      UUID scheduleId,
      String scheduleCode,
      LocalTime startTime,
      LocalTime endTime,
      int workingDaysMask,
      int gracePeriodMinutes) {}
}
