package com.faceattend.modules.department;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.faceattend.identity.AuthService;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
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
class DepartmentIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_department_test")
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

  private UUID adminId;
  private UUID hrId;
  private UUID managerId;
  private UUID departmentId;
  private UUID otherDepartmentId;
  private String adminUsername;
  private String hrUsername;
  private String managerUsername;
  private final String password = "Strong-test-password-123!";

  @BeforeEach
  void setUp() {
    adminId = UUID.randomUUID();
    hrId = UUID.randomUUID();
    managerId = UUID.randomUUID();
    departmentId = UUID.randomUUID();
    otherDepartmentId = UUID.randomUUID();
    adminUsername = "department-admin-" + UUID.randomUUID();
    hrUsername = "department-hr-" + UUID.randomUUID();
    managerUsername = "department-manager-" + UUID.randomUUID();
    insertAccount(adminId, adminUsername, "SUPER_ADMIN");
    insertAccount(hrId, hrUsername, "HR_MANAGER");
    insertAccount(managerId, managerUsername, "DEPARTMENT_MANAGER");
    jdbc.update(
        "INSERT INTO department (id, code, name) VALUES (?, ?, ?)",
        departmentId, "OPS-" + departmentId, "Operations");
    jdbc.update(
        "INSERT INTO department (id, code, name) VALUES (?, ?, ?)",
        otherDepartmentId, "FIN-" + otherDepartmentId, "Finance");
    jdbc.update(
        "INSERT INTO manager_scope (user_id, department_id, granted_by_user_id) VALUES (?, ?, ?)",
        managerId, departmentId, adminId);
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("DELETE FROM employee WHERE department_id IN (?, ?)", departmentId, otherDepartmentId);
    jdbc.update(
        "DELETE FROM manager_scope WHERE user_id IN (?, ?, ?) OR granted_by_user_id IN (?, ?, ?)",
        adminId, hrId, managerId, adminId, hrId, managerId);
    jdbc.update("DELETE FROM user_session WHERE user_id IN (?, ?, ?)", adminId, hrId, managerId);
    jdbc.update("DELETE FROM user_role WHERE user_id IN (?, ?, ?)", adminId, hrId, managerId);
    jdbc.update("DELETE FROM user_account WHERE id IN (?, ?, ?)", adminId, hrId, managerId);
    jdbc.update("DELETE FROM department WHERE id IN (?, ?)", departmentId, otherDepartmentId);
  }

  @Test
  void hrCanCreateUpdateAndDeactivateDepartmentAndAuditChanges() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    String body = departmentBody("PEOPLE-" + UUID.randomUUID(), "People", "People operations");
    String response = mockMvc
        .perform(post("/api/v1/departments")
            .header("Authorization", "Bearer " + hrToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.active").value(true))
        .andReturn().getResponse().getContentAsString();
    java.util.regex.Matcher idMatcher =
        java.util.regex.Pattern.compile("\\\"id\\\":\\\"([^\\\"]+)\\\"")
            .matcher(response);
    if (!idMatcher.find()) {
      throw new AssertionError("Department response did not contain an id");
    }
    UUID createdId = UUID.fromString(idMatcher.group(1));
    mockMvc.perform(put("/api/v1/departments/" + createdId)
        .header("Authorization", "Bearer " + hrToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(departmentBody("PEOPLE-" + UUID.randomUUID(), "People & Culture", null)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("People & Culture"));
    mockMvc.perform(post("/api/v1/departments/" + createdId + "/deactivate")
        .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isNoContent());
    Integer events = jdbc.queryForObject(
        "SELECT COUNT(*) FROM audit_event WHERE target_id = ? AND event_type IN "
            + "('DEPARTMENT_CREATED', 'DEPARTMENT_UPDATED', 'DEPARTMENT_DEACTIVATED')",
        Integer.class, createdId);
    assertEquals(3, events);
    jdbc.update("DELETE FROM department WHERE id = ?", createdId);
  }

  @Test
  void departmentCodesAreUniqueAfterCaseAndWhitespaceNormalization() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    String uniqueCode = "Customer-Care-" + UUID.randomUUID();
    mockMvc.perform(post("/api/v1/departments")
        .header("Authorization", "Bearer " + hrToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(departmentBody("  " + uniqueCode + "  ", "Customer Care", null)))
        .andExpect(status().isCreated());
    mockMvc.perform(post("/api/v1/departments")
        .header("Authorization", "Bearer " + hrToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(departmentBody(uniqueCode.toLowerCase(java.util.Locale.ROOT), "Duplicate", null)))
        .andExpect(status().isConflict());
  }

  @Test
  void departmentManagerCanReadOnlyAssignedDepartment() throws Exception {
    String managerToken = authService.login(managerUsername, password).accessToken();
    mockMvc.perform(get("/api/v1/departments/" + departmentId)
        .header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isOk());
    mockMvc.perform(get("/api/v1/departments/" + otherDepartmentId)
        .header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isForbidden());
    mockMvc.perform(get("/api/v1/departments")
        .header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1));
  }

  @Test
  void employeeCannotAdministerDepartments() throws Exception {
    UUID employeeId = UUID.randomUUID();
    String username = "department-employee-" + UUID.randomUUID();
    insertAccount(employeeId, username, "EMPLOYEE");
    String token = authService.login(username, password).accessToken();
    mockMvc.perform(post("/api/v1/departments")
        .header("Authorization", "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content(departmentBody("NOPE", "No access", null)))
        .andExpect(status().isForbidden());
    jdbc.update("DELETE FROM user_session WHERE user_id = ?", employeeId);
    jdbc.update("DELETE FROM user_role WHERE user_id = ?", employeeId);
    jdbc.update("DELETE FROM user_account WHERE id = ?", employeeId);
  }

  private String departmentBody(String code, String name, String description) {
    String descriptionJson = description == null ? "null" : "\"" + description + "\"";
    return "{\"code\":\"" + code + "\",\"name\":\"" + name
        + "\",\"description\":" + descriptionJson + "}";
  }

  private void insertAccount(UUID id, String username, String roleCode) {
    jdbc.update(
        "INSERT INTO user_account (id, username, username_normalized, password_hash, status) "
            + "VALUES (?, ?, ?, ?, 'ACTIVE')",
        id, username, username.toLowerCase(java.util.Locale.ROOT),
        passwordEncoder.encode(password));
    jdbc.update(
        "INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM role WHERE code = ?",
        id, roleCode);
  }
}
