package com.faceattend.modules.shifts;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.shifts.ShiftScheduleModels.CompanyHolidayView;
import com.faceattend.modules.shifts.ShiftScheduleModels.CompanyHolidayWriteRequest;
import com.faceattend.modules.shifts.ShiftScheduleModels.ResolvedShiftView;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftAssignmentCloseRequest;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftAssignmentView;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftAssignmentWriteRequest;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftSchedulePage;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftScheduleView;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftScheduleWriteRequest;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.time.Instant;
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
  private static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 31);
  private static final int MAX_PAGE_SIZE = 100;

  private static final String SCHEDULE_SELECT =
      """
      SELECT id, code, name, time_zone, start_time, end_time, working_days_mask,
             grace_period_minutes, active, created_at, updated_at
      FROM shift_schedule
      """;

  private static final String ASSIGNMENT_SELECT =
      """
      SELECT a.id, a.shift_schedule_id, s.code AS schedule_code, a.employee_id,
             a.department_id, a.effective_from, a.effective_to,
             a.created_at, a.updated_at
      FROM shift_schedule_assignment a
      JOIN shift_schedule s ON s.id = a.shift_schedule_id
      """;

  private static final String HOLIDAY_SELECT =
      """
      SELECT id, holiday_date, name, department_id, active, created_at, updated_at
      FROM company_holiday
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
                AND (effective_to IS NULL OR effective_to >= CURRENT_DATE)
            )
            """,
            Boolean.class,
            scheduleId);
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
  @Transactional
  public CompanyHolidayView createHoliday(CompanyHolidayWriteRequest request, Principal actor) {
    NormalizedHoliday holiday = normalizeHoliday(request);
    validateDepartment(holiday.departmentId());
    UUID id = UUID.randomUUID();
    try {
      jdbc.update(
          """
          INSERT INTO company_holiday (
            id, holiday_date, name, department_id, created_by_user_id
          ) VALUES (?, ?, ?, ?, ?)
          """,
          id,
          Date.valueOf(holiday.holidayDate()),
          holiday.name(),
          holiday.departmentId(),
          actor.userId());
    } catch (DuplicateKeyException exception) {
      throw conflict("An active holiday already exists for this date and scope");
    }
    auditEvents.record(actor.userId(), "COMPANY_HOLIDAY_CREATED", "COMPANY_HOLIDAY", id, "SUCCESS");
    return findHoliday(id);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional(readOnly = true)
  public List<CompanyHolidayView> listHolidays(
      LocalDate fromDate, LocalDate toDate, UUID departmentId) {
    validateDateRange(fromDate, toDate);
    if (departmentId != null) {
      validateDepartmentExists(departmentId);
    }
    String where = " WHERE holiday_date BETWEEN ? AND ?";
    List<Object> parameters = new ArrayList<>();
    parameters.add(Date.valueOf(fromDate));
    parameters.add(Date.valueOf(toDate));
    if (departmentId != null) {
      where += " AND (department_id IS NULL OR department_id = ?)";
      parameters.add(departmentId);
    }
    return jdbc.query(
        HOLIDAY_SELECT + where + " ORDER BY holiday_date, department_id NULLS FIRST",
        (rs, row) -> mapHoliday(rs),
        parameters.toArray());
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public CompanyHolidayView updateHoliday(
      UUID holidayId, CompanyHolidayWriteRequest request, Principal actor) {
    CompanyHolidayView current = lockHoliday(holidayId);
    if (current.holidayDate().isBefore(LocalDate.now(BUSINESS_ZONE))) {
      throw conflict("Past holiday records are immutable");
    }
    NormalizedHoliday holiday = normalizeHoliday(request);
    validateDepartment(holiday.departmentId());
    try {
      jdbc.update(
          """
          UPDATE company_holiday
          SET holiday_date = ?, name = ?, department_id = ?, updated_at = CURRENT_TIMESTAMP
          WHERE id = ?
          """,
          Date.valueOf(holiday.holidayDate()),
          holiday.name(),
          holiday.departmentId(),
          holidayId);
    } catch (DuplicateKeyException exception) {
      throw conflict("An active holiday already exists for this date and scope");
    }
    auditEvents.record(
        actor.userId(), "COMPANY_HOLIDAY_UPDATED", "COMPANY_HOLIDAY", holidayId, "SUCCESS");
    return findHoliday(holidayId);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public void deactivateHoliday(UUID holidayId, Principal actor) {
    CompanyHolidayView holiday = lockHoliday(holidayId);
    if (holiday.holidayDate().isBefore(LocalDate.now(BUSINESS_ZONE))) {
      throw conflict("Past holiday records are immutable");
    }
    jdbc.update(
        "UPDATE company_holiday SET active = FALSE, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
        holidayId);
    auditEvents.record(
        actor.userId(), "COMPANY_HOLIDAY_DEACTIVATED", "COMPANY_HOLIDAY", holidayId, "SUCCESS");
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public void reactivateHoliday(UUID holidayId, Principal actor) {
    CompanyHolidayView holiday = lockHoliday(holidayId);
    if (holiday.holidayDate().isBefore(LocalDate.now(BUSINESS_ZONE))) {
      throw conflict("Past holiday records are immutable");
    }
    try {
      jdbc.update(
          "UPDATE company_holiday SET active = TRUE, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
          holidayId);
    } catch (DuplicateKeyException exception) {
      throw conflict("An active holiday already exists for this date and scope");
    }
    auditEvents.record(
        actor.userId(), "COMPANY_HOLIDAY_REACTIVATED", "COMPANY_HOLIDAY", holidayId, "SUCCESS");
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
          employeeId, workDate, BUSINESS_TIME_ZONE, holiday, holidayName, false,
          false, false, null, null, null, null, null, null, null, 0, false);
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

  private ShiftAssignmentView findAssignment(UUID assignmentId) {
    return jdbc.query(
            ASSIGNMENT_SELECT + " WHERE a.id = ?",
            (rs, row) -> mapAssignment(rs),
            assignmentId)
        .stream()
        .findFirst()
        .orElseThrow(() -> notFound("Shift assignment not found"));
  }

  private AssignmentRecord lockAssignment(UUID assignmentId) {
    return jdbc.query(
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

  private CompanyHolidayView findHoliday(UUID holidayId) {
    return jdbc.query(
            HOLIDAY_SELECT + " WHERE id = ?",
            (rs, row) -> mapHoliday(rs),
            holidayId)
        .stream()
        .findFirst()
        .orElseThrow(() -> notFound("Company holiday not found"));
  }

  private CompanyHolidayView lockHoliday(UUID holidayId) {
    return jdbc.query(
            HOLIDAY_SELECT + " WHERE id = ? FOR UPDATE",
            (rs, row) -> mapHoliday(rs),
            holidayId)
        .stream()
        .findFirst()
        .orElseThrow(() -> notFound("Company holiday not found"));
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

  private void lockAssignmentTarget(
      UUID employeeId, UUID departmentId, LocalDate effectiveFrom) {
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
            List.of(
                targetId,
                effectiveTo == null ? MAX_DATE : effectiveTo,
                effectiveFrom));
    if (excludeAssignmentId != null) {
      sql += " AND id <> ?";
      parameters.add(excludeAssignmentId);
    }
    sql += ")";
    return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, parameters.toArray()));
  }

  private void validateDepartment(UUID departmentId) {
    if (departmentId != null) {
      validateDepartmentExists(departmentId);
      Boolean active =
          jdbc.queryForObject(
              "SELECT active FROM department WHERE id = ? FOR KEY SHARE",
              Boolean.class,
              departmentId);
      if (!Boolean.TRUE.equals(active)) {
        throw conflict("Inactive departments cannot receive company holiday overrides");
      }
    }
  }

  private void validateDepartmentExists(UUID departmentId) {
    Boolean exists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM department WHERE id = ?)",
            Boolean.class,
            departmentId);
    if (!Boolean.TRUE.equals(exists)) {
      throw notFound("Department not found");
    }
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
    return jdbc.query(
            "SELECT department_id, hire_date FROM employee WHERE id = ?",
            (rs, row) ->
                new EmployeeScheduleContext(
                    rs.getObject("department_id", UUID.class),
                    rs.getDate("hire_date").toLocalDate()),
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
    return jdbc.query(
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
    return jdbc.query(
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

  private NormalizedHoliday normalizeHoliday(CompanyHolidayWriteRequest request) {
    if (request.holidayDate().isBefore(LocalDate.now(BUSINESS_ZONE))) {
      throw badRequest("New or updated holidays must be today or in the future");
    }
    return new NormalizedHoliday(
        request.holidayDate(), request.name().trim(), request.departmentId());
  }

  private void validateDateRange(LocalDate fromDate, LocalDate toDate) {
    if (fromDate == null || toDate == null || toDate.isBefore(fromDate)) {
      throw badRequest("A valid fromDate and toDate range is required");
    }
    if (ChronoUnit.DAYS.between(fromDate, toDate) > 366) {
      throw badRequest("Holiday date ranges cannot exceed 366 days");
    }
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

  private static CompanyHolidayView mapHoliday(ResultSet rs) throws SQLException {
    return new CompanyHolidayView(
        rs.getObject("id", UUID.class),
        rs.getDate("holiday_date").toLocalDate(),
        rs.getString("name"),
        rs.getObject("department_id", UUID.class),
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

  private record NormalizedAssignment(
      UUID shiftScheduleId,
      UUID employeeId,
      UUID departmentId,
      LocalDate effectiveFrom,
      LocalDate effectiveTo) {}

  private record NormalizedHoliday(
      LocalDate holidayDate, String name, UUID departmentId) {}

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
