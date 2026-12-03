package com.faceattend.employee;

import com.faceattend.authorization.AuthorizationPolicy;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component("employeeAccessPolicy")
public class EmployeeAccessPolicy {
  private final JdbcTemplate jdbc;
  private final AuthorizationPolicy authorizationPolicy;

  public EmployeeAccessPolicy(JdbcTemplate jdbc, AuthorizationPolicy authorizationPolicy) {
    this.jdbc = jdbc;
    this.authorizationPolicy = authorizationPolicy;
  }

  public boolean canAccessEmployee(Authentication authentication, UUID employeeId) {
    if (employeeId == null || authentication == null || !authentication.isAuthenticated()) {
      return false;
    }
    if (authorizationPolicy.canManageEmployees(authentication)) {
      return true;
    }
    UUID departmentId =
        jdbc.query(
                "SELECT department_id FROM employee WHERE id = ?",
                (rs, row) -> rs.getObject("department_id", UUID.class),
                employeeId)
            .stream()
            .findFirst()
            .orElse(null);
    return departmentId != null
        && authorizationPolicy.canAccessDepartment(authentication, departmentId);
  }
}
