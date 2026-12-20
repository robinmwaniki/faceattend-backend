package com.faceattend.modules.employee;

import com.faceattend.authorization.AuthorizationPolicy;
import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.employee.EmployeeModels.EmployeePage;
import com.faceattend.modules.employee.EmployeeModels.EmployeeStatusChangeRequest;
import com.faceattend.modules.employee.EmployeeModels.EmployeeStatusHistoryEntry;
import com.faceattend.modules.employee.EmployeeModels.EmployeeView;
import com.faceattend.modules.employee.EmployeeModels.EmployeeWriteRequest;
import com.faceattend.modules.employee.EmployeeModels.EmploymentStatus;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class EmployeeService {
  private static final int MAX_PAGE_SIZE = 100;

  private static final String EMPLOYEE_SELECT =
      """
      SELECT e.id, e.employee_number, e.first_name, e.last_name, e.work_email, e.phone,
             e.department_id, d.name AS department_name, e.user_account_id, e.hire_date,
             e.active, e.employment_status, e.deactivated_at, e.created_at, e.updated_at
      FROM employee e
      JOIN department d ON d.id = e.department_id
      """;

  private final JdbcTemplate jdbc;
  private final AuthorizationPolicy authorizationPolicy;
  private final AuditEventService auditEventService;

  public EmployeeService(
      JdbcTemplate jdbc,
      AuthorizationPolicy authorizationPolicy,
      AuditEventService auditEventService) {
    this.jdbc = jdbc;
    this.authorizationPolicy = authorizationPolicy;
    this.auditEventService = auditEventService;
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public EmployeeView createEmployee(EmployeeWriteRequest request, Principal actor) {
    NormalizedEmployee employee = normalize(request);
    validateDepartment(employee.departmentId());
    validateAccountLink(employee.userAccountId());
    UUID employeeId = UUID.randomUUID();
    try {
      jdbc.update(
          """
          INSERT INTO employee (
            id, employee_number, employee_number_normalized, first_name, last_name,
            work_email, phone, department_id, user_account_id, hire_date
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
          """,
          employeeId,
          employee.employeeNumber(),
          employee.employeeNumberNormalized(),
          employee.firstName(),
          employee.lastName(),
          employee.workEmail(),
          employee.phone(),
          employee.departmentId(),
          employee.userAccountId(),
          Date.valueOf(employee.hireDate()));
    } catch (DuplicateKeyException exception) {
      throw duplicateEmployeeConflict();
    }
    recordInitialDepartmentHistory(
        employeeId, employee.departmentId(), employee.hireDate(), actor.userId());
    recordStatusHistory(
        employeeId, null, EmploymentStatus.ACTIVE, "Employee record created", actor.userId());
    auditEventService.record(actor.userId(), "EMPLOYEE_CREATED", "EMPLOYEE", employeeId, "SUCCESS");
    return findById(employeeId);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public EmployeeView updateEmployee(
      UUID employeeId, EmployeeWriteRequest request, Principal actor) {
    UUID previousDepartmentId = findDepartmentId(employeeId);
    NormalizedEmployee employee = normalize(request);
    validateDepartment(employee.departmentId());
    validateAccountLink(employee.userAccountId());
    try {
      int updated =
          jdbc.update(
              """
              UPDATE employee
              SET employee_number = ?, employee_number_normalized = ?, first_name = ?,
                  last_name = ?, work_email = ?, phone = ?, department_id = ?,
                  user_account_id = ?, hire_date = ?, updated_at = CURRENT_TIMESTAMP
              WHERE id = ?
              """,
              employee.employeeNumber(),
              employee.employeeNumberNormalized(),
              employee.firstName(),
              employee.lastName(),
              employee.workEmail(),
              employee.phone(),
              employee.departmentId(),
              employee.userAccountId(),
              Date.valueOf(employee.hireDate()),
              employeeId);
      if (updated != 1) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found");
      }
    } catch (DuplicateKeyException exception) {
      throw duplicateEmployeeConflict();
    }
    auditEventService.record(actor.userId(), "EMPLOYEE_UPDATED", "EMPLOYEE", employeeId, "SUCCESS");
    if (!previousDepartmentId.equals(employee.departmentId())) {
      recordDepartmentChange(
          employeeId, previousDepartmentId, employee.departmentId(), actor.userId());
      auditEventService.record(
          actor.userId(), "EMPLOYEE_DEPARTMENT_CHANGED", "EMPLOYEE", employeeId, "SUCCESS");
    }
    return findById(employeeId);
  }

  @PreAuthorize("@authorizationPolicy.canReadEmployee(authentication, #employeeId)")
  @Transactional(readOnly = true)
  public EmployeeView getEmployee(UUID employeeId) {
    return findById(employeeId);
  }

  @PreAuthorize("@authorizationPolicy.canListEmployees(authentication)")
  @Transactional(readOnly = true)
  public EmployeePage listEmployees(
      int page, int size, UUID departmentId, Authentication authentication) {
    if (page < 0 || page > 100000 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    }
    if (departmentId != null) {
      ensureDepartmentExists(departmentId);
    }
    if (departmentId != null && !canFilterByDepartment(authentication, departmentId)) {
      throw new AccessDeniedException("Department access denied");
    }

    StringBuilder where = new StringBuilder(" WHERE 1 = 1");
    List<Object> parameters = new ArrayList<>();
    if (!authorizationPolicy.hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER")) {
      Object principal = authentication.getPrincipal();
      if (authorizationPolicy.hasAnyRole(authentication, "DEPARTMENT_MANAGER")
          && principal instanceof Principal faceAttendPrincipal) {
        where.append(
            """
             AND e.department_id IN (
               SELECT ms.department_id FROM manager_scope ms
               JOIN department scoped_department ON scoped_department.id = ms.department_id
               WHERE ms.user_id = ? AND ms.revoked_at IS NULL
                 AND ms.granted_at <= CURRENT_TIMESTAMP
                 AND scoped_department.active = TRUE
             )
            """);
        parameters.add(faceAttendPrincipal.userId());
      } else if (authorizationPolicy.hasAnyRole(authentication, "EMPLOYEE")
          && principal instanceof Principal faceAttendPrincipal) {
        where.append(" AND e.user_account_id = ?");
        parameters.add(faceAttendPrincipal.userId());
      } else {
        throw new AccessDeniedException("Employee listing is not permitted");
      }
    }
    if (departmentId != null) {
      where.append(" AND e.department_id = ?");
      parameters.add(departmentId);
    }

    Integer total =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM employee e" + where, Integer.class, parameters.toArray());
    List<Object> pageParameters = new ArrayList<>(parameters);
    pageParameters.add(size);
    pageParameters.add((long) page * size);
    List<EmployeeView> employees =
        jdbc.query(
            EMPLOYEE_SELECT + where + " ORDER BY e.employee_number_normalized LIMIT ? OFFSET ?",
            (rs, row) -> mapEmployee(rs),
            pageParameters.toArray());
    long totalElements = total == null ? 0 : total;
    int totalPages = (int) Math.ceil((double) totalElements / size);
    return new EmployeePage(employees, totalElements, page, size, totalPages);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public EmployeeView changeEmployeeStatus(
      UUID employeeId, EmployeeStatusChangeRequest request, Principal actor) {
    String reason = request.reason().trim();
    if (reason.isEmpty()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "A status-change reason is required");
    }
    return transitionEmployeeStatus(
        employeeId, request.status(), reason, actor.userId(), "EMPLOYEE_STATUS_CHANGED");
  }

  @PreAuthorize("@authorizationPolicy.canReadEmployee(authentication, #employeeId)")
  @Transactional(readOnly = true)
  public List<EmployeeStatusHistoryEntry> getEmployeeStatusHistory(UUID employeeId) {
    ensureEmployeeExists(employeeId);
    return jdbc.query(
        """
        SELECT id, previous_status, new_status, effective_at, reason, changed_by_user_id, created_at
        FROM employee_status_history
        WHERE employee_id = ?
        ORDER BY effective_at ASC, id ASC
        """,
        (rs, row) ->
            new EmployeeStatusHistoryEntry(
                rs.getObject("id", UUID.class),
                rs.getString("previous_status") == null
                    ? null
                    : EmploymentStatus.valueOf(rs.getString("previous_status")),
                EmploymentStatus.valueOf(rs.getString("new_status")),
                rs.getTimestamp("effective_at").toInstant(),
                rs.getString("reason"),
                rs.getObject("changed_by_user_id", UUID.class),
                rs.getTimestamp("created_at").toInstant()),
        employeeId);
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public void deactivateEmployee(UUID employeeId, Principal actor) {
    EmploymentStatus current = lockEmployeeStatus(employeeId);
    if (current != EmploymentStatus.ACTIVE) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Employee is not active");
    }
    transitionLockedEmployeeStatus(
        employeeId,
        current,
        EmploymentStatus.INACTIVE,
        "Employee deactivated by authorized HR action",
        actor.userId(),
        "EMPLOYEE_DEACTIVATED");
  }

  @PreAuthorize("@authorizationPolicy.canManageEmployees(authentication)")
  @Transactional
  public void reactivateEmployee(UUID employeeId, Principal actor) {
    EmploymentStatus current = lockEmployeeStatus(employeeId);
    if (current != EmploymentStatus.INACTIVE) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Only inactive employees can be reactivated through this action");
    }
    transitionLockedEmployeeStatus(
        employeeId,
        current,
        EmploymentStatus.ACTIVE,
        "Employee reactivated by authorized HR action",
        actor.userId(),
        "EMPLOYEE_REACTIVATED");
  }

  @Transactional(readOnly = true)
  public void requireActiveEmployee(UUID employeeId, String operation) {
    Boolean eligible =
        jdbc
            .query(
                "SELECT active AND employment_status = 'ACTIVE' AS eligible FROM employee WHERE id = ?",
                (rs, row) -> rs.getBoolean("eligible"),
                employeeId)
            .stream()
            .findFirst()
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found"));
    if (!eligible) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Inactive employees cannot perform " + operation);
    }
  }

  private EmployeeView transitionEmployeeStatus(
      UUID employeeId, EmploymentStatus target, String reason, UUID actorId, String auditEvent) {
    EmploymentStatus current = lockEmployeeStatus(employeeId);
    if (!isAllowedTransition(current, target)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "Employment status transition from " + current + " to " + target + " is not permitted");
    }
    transitionLockedEmployeeStatus(employeeId, current, target, reason, actorId, auditEvent);
    return findById(employeeId);
  }

  private EmploymentStatus lockEmployeeStatus(UUID employeeId) {
    return jdbc
        .query(
            "SELECT employment_status FROM employee WHERE id = ? FOR UPDATE",
            (rs, row) -> EmploymentStatus.valueOf(rs.getString("employment_status")),
            employeeId)
        .stream()
        .findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found"));
  }

  private boolean isAllowedTransition(EmploymentStatus current, EmploymentStatus target) {
    if (current == target || current == EmploymentStatus.TERMINATED) {
      return false;
    }
    return switch (current) {
      case ACTIVE -> target != EmploymentStatus.ACTIVE;
      case ON_LEAVE, SUSPENDED ->
          target == EmploymentStatus.ACTIVE
              || target == EmploymentStatus.ON_LEAVE
              || target == EmploymentStatus.SUSPENDED
              || target == EmploymentStatus.TERMINATED;
      case INACTIVE -> target == EmploymentStatus.ACTIVE || target == EmploymentStatus.TERMINATED;
      case TERMINATED -> false;
    };
  }

  private void transitionLockedEmployeeStatus(
      UUID employeeId,
      EmploymentStatus previous,
      EmploymentStatus target,
      String reason,
      UUID actorId,
      String auditEvent) {
    boolean active = target == EmploymentStatus.ACTIVE;
    jdbc.update(
        """
        UPDATE employee
        SET employment_status = ?, active = ?, deactivated_at =
            CASE WHEN ? THEN NULL ELSE COALESCE(deactivated_at, CURRENT_TIMESTAMP) END,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        target.name(),
        active,
        active,
        employeeId);
    recordStatusHistory(employeeId, previous, target, reason, actorId);
    auditEventService.record(actorId, auditEvent, "EMPLOYEE", employeeId, "SUCCESS");
  }

  private void recordInitialDepartmentHistory(
      UUID employeeId, UUID departmentId, LocalDate effectiveFrom, UUID actorId) {
    jdbc.update(
        """
        INSERT INTO employee_department_history (
          id, employee_id, department_id, effective_from, created_by_user_id
        ) VALUES (?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        employeeId,
        departmentId,
        Date.valueOf(effectiveFrom),
        actorId);
  }

  private void recordDepartmentChange(
      UUID employeeId, UUID previousDepartmentId, UUID nextDepartmentId, UUID actorId) {
    LocalDate effectiveDate = LocalDate.now(ZoneId.of("Africa/Nairobi"));
    List<DepartmentHistoryRecord> current =
        jdbc.query(
            """
            SELECT id, effective_from
            FROM employee_department_history
            WHERE employee_id = ? AND effective_to IS NULL
            FOR UPDATE
            """,
            (rs, row) ->
                new DepartmentHistoryRecord(
                    rs.getObject("id", UUID.class), rs.getDate("effective_from").toLocalDate()),
            employeeId);

    if (current.isEmpty()) {
      LocalDate hireDate =
          jdbc.queryForObject(
              "SELECT hire_date FROM employee WHERE id = ?", LocalDate.class, employeeId);
      if (hireDate.isBefore(effectiveDate)) {
        jdbc.update(
            """
            INSERT INTO employee_department_history (
              id, employee_id, department_id, effective_from, effective_to, created_by_user_id
            ) VALUES (?, ?, ?, ?, ?, ?)
            """,
            UUID.randomUUID(),
            employeeId,
            previousDepartmentId,
            Date.valueOf(hireDate),
            Date.valueOf(effectiveDate.minusDays(1)),
            actorId);
        recordInitialDepartmentHistory(employeeId, nextDepartmentId, effectiveDate, actorId);
      } else {
        recordInitialDepartmentHistory(employeeId, nextDepartmentId, hireDate, actorId);
      }
      return;
    }

    DepartmentHistoryRecord history = current.getFirst();
    if (history.effectiveFrom().isBefore(effectiveDate)) {
      jdbc.update(
          "UPDATE employee_department_history SET effective_to = ? WHERE id = ?",
          Date.valueOf(effectiveDate.minusDays(1)),
          history.id());
      recordInitialDepartmentHistory(employeeId, nextDepartmentId, effectiveDate, actorId);
    } else {
      jdbc.update(
          "UPDATE employee_department_history SET department_id = ?, created_by_user_id = ? WHERE id = ?",
          nextDepartmentId,
          actorId,
          history.id());
    }
  }

  private void recordStatusHistory(
      UUID employeeId,
      EmploymentStatus previous,
      EmploymentStatus next,
      String reason,
      UUID actorId) {
    jdbc.update(
        """
        INSERT INTO employee_status_history (
          id, employee_id, previous_status, new_status, effective_at, reason, changed_by_user_id
        ) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, ?, ?)
        """,
        UUID.randomUUID(),
        employeeId,
        previous == null ? null : previous.name(),
        next.name(),
        reason,
        actorId);
  }

  private boolean canFilterByDepartment(Authentication authentication, UUID departmentId) {
    if (authorizationPolicy.hasAnyRole(
        authentication, "SUPER_ADMIN", "HR_MANAGER", "DEPARTMENT_MANAGER")) {
      return authorizationPolicy.canAccessDepartment(authentication, departmentId);
    }
    Object principal = authentication.getPrincipal();
    if (authorizationPolicy.hasAnyRole(authentication, "EMPLOYEE")
        && principal instanceof Principal faceAttendPrincipal) {
      Boolean linked =
          jdbc.queryForObject(
              """
              SELECT EXISTS (
                SELECT 1 FROM employee
                WHERE user_account_id = ? AND department_id = ?
              )
              """,
              Boolean.class,
              faceAttendPrincipal.userId(),
              departmentId);
      return Boolean.TRUE.equals(linked);
    }
    return false;
  }

  private void ensureDepartmentExists(UUID departmentId) {
    Boolean exists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM department WHERE id = ?)", Boolean.class, departmentId);
    if (!Boolean.TRUE.equals(exists)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found");
    }
  }

  private void validateDepartment(UUID departmentId) {
    Boolean active =
        jdbc
            .query(
                "SELECT active FROM department WHERE id = ? FOR KEY SHARE",
                (rs, row) -> rs.getBoolean("active"),
                departmentId)
            .stream()
            .findFirst()
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found"));
    if (!active) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Department is inactive");
    }
  }

  private void validateAccountLink(UUID userAccountId) {
    if (userAccountId == null) {
      return;
    }
    Boolean eligible =
        jdbc
            .query(
                "SELECT status IN ('ACTIVE', 'PENDING') AS eligible FROM user_account WHERE id = ?",
                (rs, row) -> rs.getBoolean("eligible"),
                userAccountId)
            .stream()
            .findFirst()
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User account not found"));
    if (!eligible) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Only active or pending accounts can be linked to an employee");
    }
  }

  private NormalizedEmployee normalize(EmployeeWriteRequest request) {
    String employeeNumber = request.employeeNumber().trim();
    String firstName = request.firstName().trim();
    String lastName = request.lastName().trim();
    String workEmail = normalizeOptional(request.workEmail());
    String phone = normalizeOptional(request.phone());
    return new NormalizedEmployee(
        employeeNumber,
        employeeNumber.toUpperCase(Locale.ROOT),
        firstName,
        lastName,
        workEmail == null ? null : workEmail.toLowerCase(Locale.ROOT),
        phone,
        request.departmentId(),
        request.userAccountId(),
        request.hireDate());
  }

  private UUID findDepartmentId(UUID employeeId) {
    return jdbc
        .query(
            "SELECT department_id FROM employee WHERE id = ? FOR UPDATE",
            (rs, row) -> rs.getObject("department_id", UUID.class),
            employeeId)
        .stream()
        .findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found"));
  }

  private void ensureEmployeeExists(UUID employeeId) {
    Boolean exists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM employee WHERE id = ?)", Boolean.class, employeeId);
    if (!Boolean.TRUE.equals(exists)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found");
    }
  }

  private EmployeeView findById(UUID employeeId) {
    return jdbc
        .query(EMPLOYEE_SELECT + " WHERE e.id = ?", (rs, row) -> mapEmployee(rs), employeeId)
        .stream()
        .findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found"));
  }

  private EmployeeView mapEmployee(java.sql.ResultSet rs) throws java.sql.SQLException {
    Timestamp deactivatedAt = rs.getTimestamp("deactivated_at");
    return new EmployeeView(
        rs.getObject("id", UUID.class),
        rs.getString("employee_number"),
        rs.getString("first_name"),
        rs.getString("last_name"),
        rs.getString("work_email"),
        rs.getString("phone"),
        rs.getObject("department_id", UUID.class),
        rs.getString("department_name"),
        rs.getObject("user_account_id", UUID.class),
        rs.getDate("hire_date").toLocalDate(),
        rs.getBoolean("active"),
        EmploymentStatus.valueOf(rs.getString("employment_status")),
        deactivatedAt == null ? null : deactivatedAt.toInstant(),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant());
  }

  private static String normalizeOptional(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }

  private static ResponseStatusException duplicateEmployeeConflict() {
    return new ResponseStatusException(
        HttpStatus.CONFLICT, "Employee number or account is already assigned");
  }

  private record DepartmentHistoryRecord(UUID id, LocalDate effectiveFrom) {}

  private record NormalizedEmployee(
      String employeeNumber,
      String employeeNumberNormalized,
      String firstName,
      String lastName,
      String workEmail,
      String phone,
      UUID departmentId,
      UUID userAccountId,
      LocalDate hireDate) {}
}
