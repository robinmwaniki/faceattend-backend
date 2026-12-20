package com.faceattend.authorization;

import com.faceattend.identity.AuthModels.Principal;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component("authorizationPolicy")
public class AuthorizationPolicy {
  private final JdbcTemplate jdbc;

  public AuthorizationPolicy(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public boolean hasAnyRole(Authentication authentication, String... roleCodes) {
    if (authentication == null || !authentication.isAuthenticated()) {
      return false;
    }
    return authentication.getAuthorities().stream()
        .anyMatch(
            authority ->
                Arrays.stream(roleCodes)
                    .anyMatch(role -> ("ROLE_" + role).equals(authority.getAuthority())));
  }

  public boolean canManageAccessControl(Authentication authentication) {
    return hasAnyRole(authentication, "SUPER_ADMIN");
  }

  public boolean canManageEmployees(Authentication authentication) {
    return hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER");
  }

  public boolean canManageDepartments(Authentication authentication) {
    return hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER");
  }

  public boolean canListDepartments(Authentication authentication) {
    return hasAnyRole(
        authentication, "SUPER_ADMIN", "HR_MANAGER", "DEPARTMENT_MANAGER", "EMPLOYEE");
  }

  public boolean canReadDepartment(Authentication authentication, UUID departmentId) {
    if (departmentId == null || authentication == null || !authentication.isAuthenticated()) {
      return false;
    }
    if (hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER")) {
      return true;
    }
    if (hasAnyRole(authentication, "DEPARTMENT_MANAGER")
        && canAccessDepartment(authentication, departmentId)) {
      return true;
    }
    Object principal = authentication.getPrincipal();
    if (hasAnyRole(authentication, "EMPLOYEE")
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

  public boolean canManageKiosks(Authentication authentication) {
    return hasAnyRole(authentication, "SUPER_ADMIN");
  }

  public boolean canManageMaintenanceTickets(Authentication authentication) {
    return hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER");
  }

  public boolean canReviewAttendance(Authentication authentication) {
    return hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER");
  }

  public boolean canAccessDepartment(Authentication authentication, UUID departmentId) {
    if (departmentId == null || authentication == null || !authentication.isAuthenticated()) {
      return false;
    }
    if (hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER")) {
      return true;
    }
    if (!hasAnyRole(authentication, "DEPARTMENT_MANAGER")) {
      return false;
    }
    Object principal = authentication.getPrincipal();
    if (!(principal instanceof Principal faceAttendPrincipal)) {
      return false;
    }
    Boolean allowed =
        jdbc.queryForObject(
            """
            SELECT EXISTS (
              SELECT 1
              FROM manager_scope ms
              JOIN department d ON d.id = ms.department_id
              WHERE ms.user_id = ?
                AND ms.department_id = ?
                AND ms.revoked_at IS NULL
                AND ms.granted_at <= CURRENT_TIMESTAMP
                AND d.active = TRUE
            )
            """,
            Boolean.class,
            faceAttendPrincipal.userId(),
            departmentId);
    return Boolean.TRUE.equals(allowed);
  }

  public boolean canListEmployees(Authentication authentication) {
    return hasAnyRole(
        authentication, "SUPER_ADMIN", "HR_MANAGER", "DEPARTMENT_MANAGER", "EMPLOYEE");
  }

  public boolean canReadEmployee(Authentication authentication, UUID employeeId) {
    if (employeeId == null || authentication == null || !authentication.isAuthenticated()) {
      return false;
    }
    if (hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER")) {
      return true;
    }
    List<EmployeeAccess> employeeAccess =
        jdbc.query(
            "SELECT department_id, user_account_id FROM employee WHERE id = ?",
            (rs, row) ->
                new EmployeeAccess(
                    rs.getObject("department_id", UUID.class),
                    rs.getObject("user_account_id", UUID.class)),
            employeeId);
    if (employeeAccess.isEmpty()) {
      return false;
    }
    EmployeeAccess access = employeeAccess.getFirst();
    if (hasAnyRole(authentication, "DEPARTMENT_MANAGER")
        && canAccessDepartment(authentication, access.departmentId())) {
      return true;
    }
    Object principal = authentication.getPrincipal();
    return hasAnyRole(authentication, "EMPLOYEE")
        && principal instanceof Principal faceAttendPrincipal
        && faceAttendPrincipal.userId().equals(access.userAccountId());
  }

  private record EmployeeAccess(UUID departmentId, UUID userAccountId) {}

  public boolean canAccessOwnAccount(Authentication authentication, UUID accountId) {
    if (accountId == null || authentication == null || !authentication.isAuthenticated()) {
      return false;
    }
    if (hasAnyRole(authentication, "SUPER_ADMIN", "HR_MANAGER")) {
      return true;
    }
    Object principal = authentication.getPrincipal();
    return principal instanceof Principal faceAttendPrincipal
        && accountId.equals(faceAttendPrincipal.userId());
  }
}
