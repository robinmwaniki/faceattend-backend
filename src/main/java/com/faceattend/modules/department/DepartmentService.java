package com.faceattend.modules.department;

import com.faceattend.authorization.AuthorizationPolicy;
import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.department.DepartmentModels.DepartmentPage;
import com.faceattend.modules.department.DepartmentModels.DepartmentView;
import com.faceattend.modules.department.DepartmentModels.DepartmentWriteRequest;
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
public class DepartmentService {
  private static final int MAX_PAGE_SIZE = 100;

  private static final String DEPARTMENT_SELECT =
      """
      SELECT id, code, name, active, created_at, updated_at
      FROM department
      """;

  private final JdbcTemplate jdbc;
  private final AuthorizationPolicy authorizationPolicy;
  private final AuditEventService auditEventService;

  public DepartmentService(
      JdbcTemplate jdbc,
      AuthorizationPolicy authorizationPolicy,
      AuditEventService auditEventService) {
    this.jdbc = jdbc;
    this.authorizationPolicy = authorizationPolicy;
    this.auditEventService = auditEventService;
  }

  @PreAuthorize("@authorizationPolicy.canManageDepartments(authentication)")
  @Transactional
  public DepartmentView createDepartment(DepartmentWriteRequest request, Principal actor) {
    String code = normalizeRequired(request.code());
    String normalizedCode = code.toUpperCase(Locale.ROOT);
    String name = normalizeRequired(request.name());
    UUID departmentId = UUID.randomUUID();
    try {
      jdbc.update(
          """
          INSERT INTO department (id, code, code_normalized, name)
          VALUES (?, ?, ?, ?)
          """,
          departmentId,
          code,
          normalizedCode,
          name);
    } catch (DuplicateKeyException exception) {
      throw duplicateDepartmentConflict();
    }
    auditEventService.record(
        actor.userId(), "DEPARTMENT_CREATED", "DEPARTMENT", departmentId, "SUCCESS");
    return findById(departmentId);
  }

  @PreAuthorize("@authorizationPolicy.canManageDepartments(authentication)")
  @Transactional
  public DepartmentView updateDepartment(
      UUID departmentId, DepartmentWriteRequest request, Principal actor) {
    ensureDepartmentExists(departmentId);
    String code = normalizeRequired(request.code());
    String normalizedCode = code.toUpperCase(Locale.ROOT);
    String name = normalizeRequired(request.name());
    try {
      jdbc.update(
          """
          UPDATE department
          SET code = ?, code_normalized = ?, name = ?, updated_at = CURRENT_TIMESTAMP
          WHERE id = ?
          """,
          code,
          normalizedCode,
          name,
          departmentId);
    } catch (DuplicateKeyException exception) {
      throw duplicateDepartmentConflict();
    }
    auditEventService.record(
        actor.userId(), "DEPARTMENT_UPDATED", "DEPARTMENT", departmentId, "SUCCESS");
    return findById(departmentId);
  }

  @PreAuthorize("@authorizationPolicy.canReadDepartment(authentication, #departmentId)")
  @Transactional(readOnly = true)
  public DepartmentView getDepartment(UUID departmentId) {
    return findById(departmentId);
  }

  @PreAuthorize("@authorizationPolicy.canListDepartments(authentication)")
  @Transactional(readOnly = true)
  public DepartmentPage listDepartments(
      int page, int size, Boolean active, Authentication authentication) {
    if (page < 0 || page > 100000 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    }

    StringBuilder where = new StringBuilder(" WHERE 1 = 1");
    List<Object> parameters = new ArrayList<>();
    if (!authorizationPolicy.hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER")) {
      Object principal = authentication.getPrincipal();
      if (authorizationPolicy.hasAnyRole(authentication, "DEPARTMENT_MANAGER")
          && principal instanceof Principal faceAttendPrincipal) {
        where.append(
            """
             AND id IN (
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
        where.append(
            " AND id IN (SELECT department_id FROM employee WHERE user_account_id = ?)");
        parameters.add(faceAttendPrincipal.userId());
      } else {
        throw new AccessDeniedException("Department listing is not permitted");
      }
    }
    if (active != null) {
      where.append(" AND active = ?");
      parameters.add(active);
    }

    Integer total =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM department" + where, Integer.class, parameters.toArray());
    List<Object> pageParameters = new ArrayList<>(parameters);
    pageParameters.add(size);
    pageParameters.add((long) page * size);
    List<DepartmentView> departments =
        jdbc.query(
            DEPARTMENT_SELECT + where + " ORDER BY code_normalized LIMIT ? OFFSET ?",
            (rs, row) ->
                new DepartmentView(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getBoolean("active"),
                    rs.getTimestamp("created_at").toInstant(),
                    rs.getTimestamp("updated_at").toInstant()),
            pageParameters.toArray());
    long totalElements = total == null ? 0 : total;
    int totalPages = (int) Math.ceil((double) totalElements / size);
    return new DepartmentPage(departments, totalElements, page, size, totalPages);
  }

  @PreAuthorize("@authorizationPolicy.canManageDepartments(authentication)")
  @Transactional
  public void deactivateDepartment(UUID departmentId, Principal actor) {
    lockDepartmentForLifecycle(departmentId, true);
    Boolean hasActiveEmployees =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM employee WHERE department_id = ? AND active = TRUE)",
            Boolean.class,
            departmentId);
    if (Boolean.TRUE.equals(hasActiveEmployees)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "Transfer or deactivate active employees before deactivating this department");
    }
    int updated =
        jdbc.update(
            """
            UPDATE department
            SET active = FALSE, updated_at = CURRENT_TIMESTAMP
            WHERE id = ? AND active = TRUE
            """,
            departmentId);
    if (updated != 1) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Department is already inactive");
    }
    auditEventService.record(
        actor.userId(), "DEPARTMENT_DEACTIVATED", "DEPARTMENT", departmentId, "SUCCESS");
  }

  @PreAuthorize("@authorizationPolicy.canManageDepartments(authentication)")
  @Transactional
  public void reactivateDepartment(UUID departmentId, Principal actor) {
    lockDepartmentForLifecycle(departmentId, false);
    int updated =
        jdbc.update(
            """
            UPDATE department
            SET active = TRUE, updated_at = CURRENT_TIMESTAMP
            WHERE id = ? AND active = FALSE
            """,
            departmentId);
    if (updated != 1) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Department is already active");
    }
    auditEventService.record(
        actor.userId(), "DEPARTMENT_REACTIVATED", "DEPARTMENT", departmentId, "SUCCESS");
  }

  private void lockDepartmentForLifecycle(UUID departmentId, boolean expectedActive) {
    Boolean active =
        jdbc.query(
                "SELECT active FROM department WHERE id = ? FOR UPDATE",
                (rs, row) -> rs.getBoolean("active"),
                departmentId)
            .stream()
            .findFirst()
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found"));
    if (active != expectedActive) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          expectedActive ? "Department is already inactive" : "Department is already active");
    }
  }

  private void ensureDepartmentExists(UUID departmentId) {
    Boolean exists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM department WHERE id = ?)", Boolean.class, departmentId);
    if (!Boolean.TRUE.equals(exists)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found");
    }
  }

  private DepartmentView findById(UUID departmentId) {
    return jdbc.query(
        DEPARTMENT_SELECT + " WHERE id = ?",
        (rs, row) ->
            new DepartmentView(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                rs.getBoolean("active"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()),
        departmentId)
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found"));
  }

  private static String normalizeRequired(String value) {
    if (value == null || value.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Department fields cannot be blank");
    }
    return value.trim();
  }

  private static ResponseStatusException duplicateDepartmentConflict() {
    return new ResponseStatusException(HttpStatus.CONFLICT, "Department code already exists");
  }
}
