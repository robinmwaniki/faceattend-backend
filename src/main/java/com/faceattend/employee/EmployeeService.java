package com.faceattend.employee;

import com.faceattend.employee.EmployeeModels.EmployeePage;
import com.faceattend.employee.EmployeeModels.EmployeeRequest;
import com.faceattend.employee.EmployeeModels.EmployeeView;
import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class EmployeeService {
  private static final int MAX_PAGE_SIZE = 100;
  private final JdbcTemplate jdbc;
  private final AuditEventService audit;
  public EmployeeService(JdbcTemplate jdbc, AuditEventService audit) {
    this.jdbc = jdbc;
    this.audit = audit;
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication) or @authorizationPolicy.canAccessDepartment(authentication, #request.departmentId())")
  @Transactional
  public EmployeeView create(EmployeeRequest request, Principal actor) {
    ensureDepartmentActive(request.departmentId());
    ensureAccountAvailable(request.userAccountId(), null);
    try {
      EmployeeView employee = jdbc.queryForObject(
          """
          INSERT INTO employee (employee_number, employee_number_normalized, first_name, last_name,
            work_email, phone_number, department_id, user_account_id, hired_at)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING *
          """,
          EmployeeService::mapEmployee, request.employeeNumber().trim(), normalize(request.employeeNumber()),
          request.firstName().trim(), request.lastName().trim(), normalizeNullable(request.workEmail()),
          normalizeNullable(request.phoneNumber()), request.departmentId(), request.userAccountId(),
          request.hiredAt() == null ? null : Date.valueOf(request.hiredAt()));
      audit.record(actor.userId(), "EMPLOYEE_CREATED", "EMPLOYEE", employee.id(), "SUCCESS");
      return employee;
    } catch (DataIntegrityViolationException exception) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Employee number or linked account is already in use");
    }
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication) or @employeeAccessPolicy.canAccessEmployee(authentication, #employeeId)")
  @Transactional(readOnly = true)
  public EmployeeView get(UUID employeeId) { return findEmployee(employeeId); }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication) or @authorizationPolicy.canAccessDepartment(authentication, #departmentId)")
  @Transactional(readOnly = true)
  public EmployeePage list(UUID departmentId, String search, int page, int size, boolean includeInactive) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    String pattern = "%" + (search == null ? "" : search.trim().toLowerCase(Locale.ROOT)) + "%";
    String statusClause = includeInactive ? "" : " AND employment_status = 'ACTIVE'";
    String departmentClause = departmentId == null ? "" : " AND department_id = ?";
    String filter = " WHERE (lower(employee_number) LIKE ? OR lower(first_name) LIKE ? OR lower(last_name) LIKE ?)" + statusClause + departmentClause;
    Long total = jdbc.queryForObject("SELECT COUNT(*) FROM employee" + filter, Long.class, countArgs(pattern, departmentId));
    List<EmployeeView> items = jdbc.query(
        "SELECT * FROM employee" + filter + " ORDER BY created_at DESC, id LIMIT ? OFFSET ?",
        EmployeeService::mapEmployee, listArgs(pattern, departmentId, size, (long) page * size));
    long count = total == null ? 0 : total;
    return new EmployeePage(items, page, size, count, (int) Math.ceil((double) count / size));
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication) or (@employeeAccessPolicy.canAccessEmployee(authentication, #employeeId) and @authorizationPolicy.canAccessDepartment(authentication, #request.departmentId()))")
  @Transactional
  public EmployeeView update(UUID employeeId, EmployeeRequest request, Principal actor) {
    findEmployee(employeeId);
    ensureDepartmentActive(request.departmentId());
    ensureAccountAvailable(request.userAccountId(), employeeId);
    try {
      EmployeeView updated = jdbc.queryForObject(
          """
          UPDATE employee SET employee_number = ?, employee_number_normalized = ?, first_name = ?,
            last_name = ?, work_email = ?, phone_number = ?, department_id = ?, user_account_id = ?,
            hired_at = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ? RETURNING *
          """,
          EmployeeService::mapEmployee, request.employeeNumber().trim(), normalize(request.employeeNumber()),
          request.firstName().trim(), request.lastName().trim(), normalizeNullable(request.workEmail()),
          normalizeNullable(request.phoneNumber()), request.departmentId(), request.userAccountId(),
          request.hiredAt() == null ? null : Date.valueOf(request.hiredAt()), employeeId);
      audit.record(actor.userId(), "EMPLOYEE_UPDATED", "EMPLOYEE", employeeId, "SUCCESS");
      return updated;
    } catch (DataIntegrityViolationException exception) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Employee number or linked account is already in use");
    }
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication) or @employeeAccessPolicy.canAccessEmployee(authentication, #employeeId)")
  @Transactional
  public void setActive(UUID employeeId, boolean active, Principal actor) {
    EmployeeView current = findEmployee(employeeId);
    if (active == "ACTIVE".equals(current.employmentStatus())) return;
    jdbc.update(
        "UPDATE employee SET employment_status = ?, deactivated_at = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
        active ? "ACTIVE" : "INACTIVE", active ? null : Timestamp.from(Instant.now()), employeeId);
    audit.record(actor.userId(), active ? "EMPLOYEE_REACTIVATED" : "EMPLOYEE_DEACTIVATED",
        "EMPLOYEE", employeeId, "SUCCESS");
  }

  private EmployeeView findEmployee(UUID id) {
    return jdbc.query("SELECT * FROM employee WHERE id = ?", EmployeeService::mapEmployee, id)
        .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found"));
  }
  private void ensureDepartmentActive(UUID id) {
    Boolean active = jdbc.queryForObject("SELECT active FROM department WHERE id = ?", Boolean.class, id);
    if (!Boolean.TRUE.equals(active)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Department is missing or inactive");
  }
  private void ensureAccountAvailable(UUID id, UUID employeeId) {
    if (id == null) return;
    Boolean available = jdbc.queryForObject(
        "SELECT NOT EXISTS (SELECT 1 FROM employee WHERE user_account_id = ? AND (? IS NULL OR employee.id <> ?))",
        Boolean.class, id, employeeId, employeeId);
    if (!Boolean.TRUE.equals(available)) throw new ResponseStatusException(HttpStatus.CONFLICT, "User account is already linked to an employee");
  }
  private static EmployeeView mapEmployee(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
    Date hired = rs.getDate("hired_at");
    Timestamp deactivated = rs.getTimestamp("deactivated_at");
    return new EmployeeView(rs.getObject("id", UUID.class), rs.getString("employee_number"),
        rs.getString("first_name"), rs.getString("last_name"), rs.getString("work_email"),
        rs.getString("phone_number"), rs.getObject("department_id", UUID.class),
        rs.getObject("user_account_id", UUID.class), rs.getString("employment_status"),
        hired == null ? null : hired.toLocalDate(), rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant(), deactivated == null ? null : deactivated.toInstant());
  }
  private static String normalize(String value) { return value.trim().toUpperCase(Locale.ROOT); }
  private static String normalizeNullable(String value) { return value == null || value.isBlank() ? null : value.trim(); }
  private static Object[] countArgs(String p, UUID d) {
    return d == null ? new Object[] {p, p, p} : new Object[] {p, p, p, d};
  }
  private static Object[] listArgs(String p, UUID d, int s, long o) {
    return d == null ? new Object[] {p, p, p, s, o} : new Object[] {p, p, p, d, s, o};
  }
}
