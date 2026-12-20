package com.faceattend.modules.shifts;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.shifts.ShiftScheduleModels.CompanyHolidayView;
import com.faceattend.modules.shifts.ShiftScheduleModels.CompanyHolidayWriteRequest;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CompanyHolidayService {
  private static final ZoneId BUSINESS_ZONE = ShiftScheduleCalculator.BUSINESS_ZONE;
  private static final String HOLIDAY_SELECT =
      """
      SELECT id, holiday_date, name, department_id, active, created_at, updated_at
      FROM company_holiday
      """;

  private final JdbcTemplate jdbc;
  private final AuditEventService auditEvents;

  public CompanyHolidayService(JdbcTemplate jdbc, AuditEventService auditEvents) {
    this.jdbc = jdbc;
    this.auditEvents = auditEvents;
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

  private record NormalizedHoliday(
      LocalDate holidayDate, String name, UUID departmentId) {}
}
