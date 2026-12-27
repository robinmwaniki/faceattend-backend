package com.faceattend.authorization;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.identity.AuthService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class AuthorizationIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_rbac_test")
          .withUsername("faceattend_test")
          .withPassword("test-only-password");

  @DynamicPropertySource
  static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private AuthService authService;
  @Autowired private AuthorizationPolicy authorizationPolicy;

  private final UUID adminId = UUID.randomUUID();
  private final UUID employeeId = UUID.randomUUID();
  private final UUID managerId = UUID.randomUUID();
  private final UUID departmentId = UUID.randomUUID();
  private final UUID otherDepartmentId = UUID.randomUUID();
  private final String password = "Strong-test-password-123!";
  private final String adminUsername = "rbac-admin-" + UUID.randomUUID();
  private final String employeeUsername = "rbac-employee-" + UUID.randomUUID();

  @BeforeEach
  void setUp() {
    insertAccount(adminId, adminUsername, "SUPER_ADMIN");
    insertAccount(employeeId, employeeUsername, "EMPLOYEE");
    insertAccount(managerId, "rbac-manager-" + UUID.randomUUID(), "DEPARTMENT_MANAGER");
    jdbc.update(
        "INSERT INTO department (id, code, name) VALUES (?, ?, ?)",
        departmentId,
        "D-" + departmentId,
        "Scoped department");
    jdbc.update(
        "INSERT INTO department (id, code, name) VALUES (?, ?, ?)",
        otherDepartmentId,
        "D-" + otherDepartmentId,
        "Other department");
    jdbc.update(
        "INSERT INTO manager_scope (user_id, department_id, granted_by_user_id) VALUES (?, ?, ?)",
        managerId,
        departmentId,
        adminId);
  }

  @AfterEach
  void cleanUp() {
    jdbc.update(
        "DELETE FROM access_control_audit WHERE actor_user_id IN (?, ?, ?) OR target_user_id IN (?, ?, ?)",
        adminId,
        employeeId,
        managerId,
        adminId,
        employeeId,
        managerId);
    jdbc.update(
        "DELETE FROM manager_scope WHERE user_id IN (?, ?, ?) OR granted_by_user_id IN (?, ?, ?)",
        adminId,
        employeeId,
        managerId,
        adminId,
        employeeId,
        managerId);
    jdbc.update(
        "DELETE FROM user_session WHERE user_id IN (?, ?, ?)", adminId, employeeId, managerId);
    jdbc.update("DELETE FROM user_role WHERE user_id IN (?, ?, ?)", adminId, employeeId, managerId);
    jdbc.update("DELETE FROM user_account WHERE id IN (?, ?, ?)", adminId, employeeId, managerId);
    jdbc.update("DELETE FROM department WHERE id IN (?, ?)", departmentId, otherDepartmentId);
  }

  @Test
  void departmentManagerCanAccessOnlyAnActiveExplicitlyGrantedDepartment() {
    var managerAuthentication =
        new UsernamePasswordAuthenticationToken(
            new Principal(managerId, "department-manager", List.of()),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_DEPARTMENT_MANAGER")));

    assertTrue(authorizationPolicy.canAccessDepartment(managerAuthentication, departmentId));
    assertFalse(authorizationPolicy.canAccessDepartment(managerAuthentication, otherDepartmentId));

    jdbc.update(
        "UPDATE manager_scope SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = ? AND department_id = ?",
        managerId,
        departmentId);
    assertFalse(authorizationPolicy.canAccessDepartment(managerAuthentication, departmentId));
  }

  @Test
  void employeeCannotGrantRolesButSuperAdminCanAndChangesAreAudited() throws Exception {
    String employeeToken = authService.login(employeeUsername, password).accessToken();
    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/roles/HR_MANAGER")
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());

    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/roles/HR_MANAGER")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isNoContent());

    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/roles/HR_MANAGER")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isNoContent());

    Integer grants =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM access_control_audit WHERE actor_user_id = ? AND target_user_id = ? AND action = 'ROLE_GRANTED' AND role_code = 'HR_MANAGER'",
            Integer.class,
            adminId,
            employeeId);
    org.junit.jupiter.api.Assertions.assertEquals(1, grants);
  }

  @Test
  void lastActiveSuperAdminCannotRevokeTheirOwnRole() throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            delete("/api/v1/admin/users/" + adminId + "/roles/SUPER_ADMIN")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isConflict());

    Integer remaining =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM user_role ur JOIN role r ON r.id = ur.role_id WHERE ur.user_id = ? AND r.code = 'SUPER_ADMIN'",
            Integer.class,
            adminId);
    org.junit.jupiter.api.Assertions.assertEquals(1, remaining);
  }

  @Test
  void humanResourcesRoleHasCrossDepartmentAccessButEmployeeDoesNot() {
    var hrAuthentication =
        new UsernamePasswordAuthenticationToken(
            new Principal(employeeId, employeeUsername, List.of()),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_HR_MANAGER")));
    var employeeAuthentication =
        new UsernamePasswordAuthenticationToken(
            new Principal(employeeId, employeeUsername, List.of()),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_EMPLOYEE")));

    assertTrue(authorizationPolicy.canAccessDepartment(hrAuthentication, otherDepartmentId));
    assertFalse(authorizationPolicy.canAccessDepartment(employeeAuthentication, otherDepartmentId));
  }

  @Test
  void employeeCanReadOwnAttendanceHistoryButAdminCannotUseEmployeeEndpoint() throws Exception {
    String employeeToken = authService.login(employeeUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/me/attendance-sessions")
                .header("Authorization", "Bearer " + employeeToken)
                .param("page", "0")
                .param("size", "25"))
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.content")
                .isArray())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                    "$.totalElements")
                .value(0));

    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/me/attendance-sessions").header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isForbidden());
  }

  @Test
  void kioskFleetAggregateIsAvailableToHrAndSuperAdminButNotEmployees() throws Exception {
    String employeeToken = authService.login(employeeUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/attendance-dashboard/kiosk-fleet")
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());

    jdbc.update(
        "INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM role WHERE code = 'HR_MANAGER'",
        employeeId);
    String hrToken = authService.login(employeeUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/attendance-dashboard/kiosk-fleet")
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                    "$.totalKiosks")
                .value(0));

    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/attendance-dashboard/kiosk-fleet")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk());
  }

  @Test
  void attendanceReviewPermissionIsLimitedToHrAndSuperAdmin() {
    var hrAuthentication =
        new UsernamePasswordAuthenticationToken(
            new Principal(employeeId, employeeUsername, List.of()),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_HR_MANAGER")));
    var adminAuthentication =
        new UsernamePasswordAuthenticationToken(
            new Principal(adminId, adminUsername, List.of()),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
    var employeeAuthentication =
        new UsernamePasswordAuthenticationToken(
            new Principal(employeeId, employeeUsername, List.of()),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_EMPLOYEE")));
    var managerAuthentication =
        new UsernamePasswordAuthenticationToken(
            new Principal(managerId, "department-manager", List.of()),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_DEPARTMENT_MANAGER")));

    assertTrue(authorizationPolicy.canReviewAttendance(hrAuthentication));
    assertTrue(authorizationPolicy.canReviewAttendance(adminAuthentication));
    assertFalse(authorizationPolicy.canReviewAttendance(employeeAuthentication));
    assertFalse(authorizationPolicy.canReviewAttendance(managerAuthentication));
  }

  @Test
  void attendancePdfExportIsAvailableOnlyToHrAndSuperAdmin() throws Exception {
    java.time.LocalDate workDate = java.time.LocalDate.now(java.time.ZoneId.of("Africa/Nairobi"));
    String employeeToken = authService.login(employeeUsername, password).accessToken();

    mockMvc
        .perform(
            get("/api/v1/admin/reports/attendance.pdf")
                .header("Authorization", "Bearer " + employeeToken)
                .param("fromDate", workDate.toString())
                .param("toDate", workDate.toString()))
        .andExpect(status().isForbidden());

    jdbc.update(
        "INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM role WHERE code = 'HR_MANAGER'",
        employeeId);
    String hrToken = authService.login(employeeUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/reports/attendance.pdf")
                .header("Authorization", "Bearer " + hrToken)
                .param("fromDate", workDate.toString())
                .param("toDate", workDate.toString()))
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .contentTypeCompatibleWith(org.springframework.http.MediaType.APPLICATION_PDF))
        .andExpect(
            result ->
                org.assertj.core.api.Assertions.assertThat(
                        result.getResponse().getContentAsByteArray())
                    .isNotEmpty());

    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/reports/attendance.pdf")
                .header("Authorization", "Bearer " + adminToken)
                .param("fromDate", workDate.toString())
                .param("toDate", workDate.toString()))
        .andExpect(status().isOk());
  }

  @Test
  void attendanceExcelExportIsAvailableOnlyToHrAndSuperAdmin() throws Exception {
    java.time.LocalDate workDate = java.time.LocalDate.now(java.time.ZoneId.of("Africa/Nairobi"));
    String employeeToken = authService.login(employeeUsername, password).accessToken();

    mockMvc
        .perform(
            get("/api/v1/admin/reports/attendance.xlsx")
                .header("Authorization", "Bearer " + employeeToken)
                .param("fromDate", workDate.toString())
                .param("toDate", workDate.toString()))
        .andExpect(status().isForbidden());

    jdbc.update(
        "INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM role WHERE code = 'HR_MANAGER'",
        employeeId);
    String hrToken = authService.login(employeeUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/reports/attendance.xlsx")
                .header("Authorization", "Bearer " + hrToken)
                .param("fromDate", workDate.toString())
                .param("toDate", workDate.toString()))
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .contentTypeCompatibleWith(
                    org.springframework.http.MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")))
        .andExpect(
            result ->
                org.assertj.core.api.Assertions.assertThat(
                        result.getResponse().getContentAsByteArray())
                    .isNotEmpty());

    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/reports/attendance.xlsx")
                .header("Authorization", "Bearer " + adminToken)
                .param("fromDate", workDate.toString())
                .param("toDate", workDate.toString()))
        .andExpect(status().isOk());
  }


  @Test
  void prometheusScrapeEndpointRequiresSuperAdminAuthorization() throws Exception {
    mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());

    String employeeToken = authService.login(employeeUsername, password).accessToken();
    mockMvc
        .perform(
            get("/actuator/prometheus")
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());

    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            get("/actuator/prometheus")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .string(org.hamcrest.Matchers.containsString("jvm_memory_used_bytes")));
  }

  private void insertAccount(UUID id, String username, String roleCode) {
    jdbc.update(
        "INSERT INTO user_account (id, username, username_normalized, password_hash, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
        id,
        username,
        username.toLowerCase(java.util.Locale.ROOT),
        passwordEncoder.encode(password));
    jdbc.update(
        "INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM role WHERE code = ?",
        id,
        roleCode);
  }
}
