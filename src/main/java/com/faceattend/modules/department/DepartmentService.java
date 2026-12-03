package com.faceattend.modules.department;

import com.faceattend.authorization.AuthorizationPolicy;
import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.department.DepartmentModels.DepartmentPage;
import com.faceattend.modules.department.DepartmentModels.DepartmentView;
import com.faceattend.modules.department.DepartmentModels.DepartmentWriteRequest;
import java.sql.Timestamp;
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
  private static final String SELECT =
      "SELECT id, code, name, description, active, created_at, updated_at FROM department";

  private final JdbcTemplate jdbc;
  private final AuthorizationPolicy authorizationPolicy;
  private final AuditEventService audit;

  public DepartmentService(
      JdbcTemplate jdbc, AuthorizationPolicy authorizationPolicy, AuditEventService audit) {
    this.jdbc = jdbc;
    this.authorizationPolicy = authorizationPolicy;
    this.audit = audit;
  }

  @PreAuthorize("@authorizationPolicy.canManageDepartments(authentication)")
  @Transactional
  public DepartmentView create(DepartmentWriteRequest request, Principal actor) {
    NormalizedDepartment department = normalize(request);
    UUID id = UUID.randomUUID();
    try {
      jdbc.update(
          """
          INSERT INTO department (id, code, code_normalized, name, description)
          VALUES (?, ?, ?, ?, ?)
          """,
          id, department.code(), department.normalizedCode(), department.name(),
          department.description());
    } catch (DuplicateKeyException exception) {
      throw duplicateCode();
    }
    audit.record(actor.userId(), "DEPARTMENT_CREATED", "DEPARTMENT", id, "SUCCESS");
    return find(id);
  }

  @PreAuthorize("@authorizationPolicy.canManageDepartments(authentication)")
  @Transactional
  public DepartmentView update(UUID id, DepartmentWriteRequest request, Principal actor) {
    ensureExists(id);
    NormalizedDepartment department = normalize(request);
    try {
      int changed = jdbc.update(
          """
          UPDATE department SET code = ?, code_normalized = ?, name = ?,
            description = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?
          """,
          department.code(), department.normalizedCode(), department.name(),
          department.description(), id);
      if (changed != 1) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found");
      }
    } catch (DuplicateKeyException exception) {
      throw duplicateCode();
    }
    audit.record(actor.userId(), "DEPARTMENT_UPDATED", "DEPARTMENT", id, "SUCCESS");
    return find(id);
  }

  @PreAuthorize("@authorizationPolicy.canReadDepartments(authentication)")
  @Transactional(readOnly = true)
  public DepartmentPage list(
      int page, int size, boolean includeInactive, Authentication authentication) {
    validatePage(page, size);
    StringBuilder where = new StringBuilder(" WHERE 1 = 1");
    if (!includeInactive || !authorizationPolicy.canManageDepartments(authentication)) {
      where.append(" AND active = TRUE");
    }
    if (!authorizationPolicy.hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER")) {
      Object principal = authentication.getPrincipal();
      if (principal instanceof Principal user) {
        where.append("""
             AND id IN (
               SELECT department_id FROM manager_scope
               WHERE user_id = ? AND revoked_at IS NULL
                 AND granted_at <= CURRENT_TIMESTAMP
             )
            """);
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM department" + where,
            Integer.class, user.userId());
        List<DepartmentView> rows = jdbc.query(
            SELECT + where + " ORDER BY code_normalized LIMIT ? OFFSET ?",
            (rs, row) -> map(rs), user.userId(), size, (long) page * size);
        long total = count == null ? 0 : count;
        return new DepartmentPage(rows, total, page, size,
            (int) Math.ceil((double) total / size));
      }
      throw new AccessDeniedException("Department listing is not permitted");
    }
    Integer count = jdbc.queryForObject(
        "SELECT COUNT(*) FROM department" + where, Integer.class);
    List<DepartmentView> rows = jdbc.query(
        SELECT + where + " ORDER BY code_normalized LIMIT ? OFFSET ?",
        (rs, row) -> map(rs), size, (long) page * size);
    long total = count == null ? 0 : count;
    return new DepartmentPage(rows, total, page, size,
        (int) Math.ceil((double) total / size));
  }

  @PreAuthorize("@authorizationPolicy.canReadDepartment(authentication, #departmentId)")
  @Transactional(readOnly = true)
  public DepartmentView get(UUID departmentId, Authentication authentication) {
    return find(departmentId);
  }

  @PreAuthorize("@authorizationPolicy.canManageDepartments(authentication)")
  @Transactional
  public void deactivate(UUID id, Principal actor) {
    int changed = jdbc.update(
        "UPDATE department SET active = FALSE, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = ? AND active = TRUE", id);
    if (changed != 1) {
      ensureExists(id);
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Department is already inactive");
    }
    audit.record(actor.userId(), "DEPARTMENT_DEACTIVATED", "DEPARTMENT", id, "SUCCESS");
  }

  @PreAuthorize("@authorizationPolicy.canManageDepartments(authentication)")
  @Transactional
  public void reactivate(UUID id, Principal actor) {
    int changed = jdbc.update(
        "UPDATE department SET active = TRUE, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = ? AND active = FALSE", id);
    if (changed != 1) {
      ensureExists(id);
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Department is already active");
    }
    audit.record(actor.userId(), "DEPARTMENT_REACTIVATED", "DEPARTMENT", id, "SUCCESS");
  }

  private DepartmentView find(UUID id) {
    return jdbc.query(SELECT + " WHERE id = ?", (rs, row) -> map(rs), id).stream()
        .findFirst().orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found"));
  }

  private void ensureExists(UUID id) {
    Boolean exists = jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM department WHERE id = ?)", Boolean.class, id);
    if (!Boolean.TRUE.equals(exists)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found");
    }
  }

  private static DepartmentView map(java.sql.ResultSet rs) throws java.sql.SQLException {
    Timestamp created = rs.getTimestamp("created_at");
    Timestamp updated = rs.getTimestamp("updated_at");
    return new DepartmentView(
        rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
        rs.getString("description"), rs.getBoolean("active"),
        created.toInstant(), updated.toInstant());
  }

  private static NormalizedDepartment normalize(DepartmentWriteRequest request) {
    String code = request.code().trim();
    String name = request.name().trim();
    String description = request.description() == null || request.description().isBlank()
        ? null : request.description().trim();
    if (code.isEmpty() || name.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Department code and name are required");
    }
    return new NormalizedDepartment(code, code.toUpperCase(Locale.ROOT), name, description);
  }

  private static void validatePage(int page, int size) {
    if (page < 0 || page > 100000 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    }
  }

  private static ResponseStatusException duplicateCode() {
    return new ResponseStatusException(
        HttpStatus.CONFLICT, "Department code is already in use");
  }

  private record NormalizedDepartment(
      String code, String normalizedCode, String name, String description) {}
}
