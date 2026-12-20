package com.faceattend.modules.department;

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
  private UUID employeeId;
  private UUID departmentA;
  private UUID departmentB;
  private String adminUsername;
  private String hrUsername;
  private String managerUsername;
  private String employeeUsername;
  private final String password = "Strong-test-password-123!";

  @BeforeEach
  void setUp() {
    adminId = UUID.randomUUID();
    hrId = UUID.randomUUID();
    managerId = UUID.randomUUID();
    employeeId = UUID.randomUUID();
    departmentA = UUID.randomUUID();
    departmentB = UUID.randomUUID();
    adminUsername = "department-admin-" + UUID.randomUUID();
    hrUsername = "department-hr-" + UUID.randomUUID();
    managerUsername = "department-manager-" + UUID.randomUUID();
    employeeUsername = "department-employee-" + UUID.randomUUID();

    insertDepartment(departmentA, "D-" + departmentA, "Department A");
    insertDepartment(departmentB, "D-" + departmentB, "Department B");
    insertAccount(adminId, adminUsername, "SUPER_ADMIN");
    insertAccount(hrId, hrUsername, "HR_MANAGER");
    insertAccount(managerId, managerUsername, "DEPARTMENT_MANAGER");
    insertAccount(employeeId, employeeUsername, "EMPLOYEE");
    jdbc.update(
        "INSERT INTO manager_scope (user_id, department_id, granted_by_user_id) VALUES (?, ?, ?)",
        managerId,
        departmentA,
        adminId);
  }

  @AfterEach
  void cleanUp() {
    jdbc.update(
        "DELETE FROM employee_status_history WHERE employee_id IN "
            + "(SELECT id FROM employee WHERE department_id IN (?, ?))",
        departmentA,
        departmentB);
    jdbc.update(
        "DELETE FROM employee_department_history WHERE employee_id IN "
            + "(SELECT id FROM employee WHERE department_id IN (?, ?))",
        departmentA,
        departmentB);
    jdbc.update("DELETE FROM employee WHERE department_id IN (?, ?)", departmentA, departmentB);
    jdbc.update(
        "DELETE FROM manager_scope WHERE user_id IN (?, ?, ?, ?) OR granted_by_user_id IN (?, ?, ?, ?)",
        adminId,
        hrId,
        managerId,
        employeeId,
        adminId,
        hrId,
        managerId,
        employeeId);
    jdbc.update(
        "DELETE FROM user_session WHERE user_id IN (?, ?, ?, ?)",
        adminId,
        hrId,
        managerId,
        employeeId);
    jdbc.update(
        "DELETE FROM user_role WHERE user_id IN (?, ?, ?, ?)",
        adminId,
        hrId,
        managerId,
        employeeId);
    jdbc.update(
        "DELETE FROM user_account WHERE id IN (?, ?, ?, ?)", adminId, hrId, managerId, employeeId);
    jdbc.update("DELETE FROM department WHERE code = 'OPS-01'");
    jdbc.update("DELETE FROM department WHERE id IN (?, ?)", departmentA, departmentB);
  }

  @Test
  void hrCanCreateUpdateAndListDepartmentsAndDuplicateCodesAreRejected() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    String request = "{\"code\":\"OPS-01\",\"name\":\"Operations\"}";
    String created =
        mockMvc
            .perform(
                post("/api/v1/departments")
                    .header("Authorization", "Bearer " + hrToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(request))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.code").value("OPS-01"))
            .andExpect(jsonPath("$.active").value(true))
            .andReturn()
            .getResponse()
            .getContentAsString();
    int idStart = created.indexOf("id") + 5;
    String id = created.substring(idStart, created.indexOf('"', idStart));

    mockMvc
        .perform(
            post("/api/v1/departments")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"ops-01\",\"name\":\"Duplicate\"}"))
        .andExpect(status().isConflict());

    mockMvc
        .perform(
            put("/api/v1/departments/" + id)
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"OPS-01\",\"name\":\"Operations and Support\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Operations and Support"));

    mockMvc
        .perform(get("/api/v1/departments").header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(3));

    Integer auditEvents =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE target_id = ? AND event_type IN "
                + "('DEPARTMENT_CREATED', 'DEPARTMENT_UPDATED')",
            Integer.class,
            UUID.fromString(id));
    org.junit.jupiter.api.Assertions.assertEquals(2, auditEvents);
  }

  @Test
  void departmentManagerCanOnlyReadExplicitlyScopedDepartments() throws Exception {
    String managerToken = authService.login(managerUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/departments/" + departmentA)
                .header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            get("/api/v1/departments/" + departmentB)
                .header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(get("/api/v1/departments").header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1));
  }

  @Test
  void employeeCanReadOnlyTheirOwnDepartment() throws Exception {
    jdbc.update(
        """
        INSERT INTO employee (
          id, employee_number, employee_number_normalized, first_name, last_name,
          department_id, user_account_id, hire_date
        ) VALUES (?, ?, ?, ?, ?, ?, ?, DATE '2024-01-15')
        """,
        UUID.randomUUID(),
        "EMP-SELF",
        "EMP-SELF",
        "Test",
        "Employee",
        departmentA,
        employeeId);
    String employeeToken = authService.login(employeeUsername, password).accessToken();

    mockMvc
        .perform(
            get("/api/v1/departments/" + departmentA)
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            get("/api/v1/departments/" + departmentB)
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(get("/api/v1/departments").header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1));
  }

  @Test
  void activeEmployeesMustBeTransferredOrDeactivatedBeforeDepartmentDeactivation()
      throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    jdbc.update(
        """
        INSERT INTO employee (
          id, employee_number, employee_number_normalized, first_name, last_name,
          department_id, hire_date
        ) VALUES (?, ?, ?, ?, ?, ?, DATE '2024-01-15')
        """,
        UUID.randomUUID(),
        "EMP-ACTIVE",
        "EMP-ACTIVE",
        "Active",
        "Employee",
        departmentA);

    mockMvc
        .perform(
            post("/api/v1/departments/" + departmentA + "/deactivate")
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isConflict());

    jdbc.update(
        "UPDATE employee SET active = FALSE, employment_status = 'INACTIVE', "
            + "deactivated_at = CURRENT_TIMESTAMP WHERE department_id = ?",
        departmentA);
    mockMvc
        .perform(
            post("/api/v1/departments/" + departmentA + "/deactivate")
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(
            post("/api/v1/departments/" + departmentA + "/reactivate")
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isNoContent());

    Integer auditEvents =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE target_id = ? AND event_type IN "
                + "('DEPARTMENT_DEACTIVATED', 'DEPARTMENT_REACTIVATED')",
            Integer.class,
            departmentA);
    org.junit.jupiter.api.Assertions.assertEquals(2, auditEvents);
  }

  @Test
  void employeeDepartmentReassignmentIsAudited() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    String createBody =
        """
        {"employeeNumber":"EMP-MOVE","firstName":"Test","lastName":"Employee",
         "departmentId":"%s","hireDate":"2024-01-15"}
        """
            .formatted(departmentA);
    String created =
        mockMvc
            .perform(
                post("/api/v1/employees")
                    .header("Authorization", "Bearer " + hrToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(createBody))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    int idStart = created.indexOf("id") + 5;
    String employeeRecordId = created.substring(idStart, created.indexOf('"', idStart));

    String updateBody =
        """
        {"employeeNumber":"EMP-MOVE","firstName":"Test","lastName":"Employee",
         "departmentId":"%s","hireDate":"2024-01-15"}
        """
            .formatted(departmentB);
    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeRecordId)
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(updateBody))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.departmentId").value(departmentB.toString()));

    Integer assignmentEvents =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE target_id = ? "
                + "AND event_type = 'EMPLOYEE_DEPARTMENT_CHANGED'",
            Integer.class,
            UUID.fromString(employeeRecordId));
    org.junit.jupiter.api.Assertions.assertEquals(1, assignmentEvents);
  }

  @Test
  void departmentManagementIsDeniedToDepartmentManagersAndEmployees() throws Exception {
    String managerToken = authService.login(managerUsername, password).accessToken();
    String employeeToken = authService.login(employeeUsername, password).accessToken();
    String request = "{\"code\":\"NEW-01\",\"name\":\"New Department\"}";

    mockMvc
        .perform(
            post("/api/v1/departments")
                .header("Authorization", "Bearer " + managerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            post("/api/v1/departments")
                .header("Authorization", "Bearer " + employeeToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isForbidden());
  }

  private void insertDepartment(UUID id, String code, String name) {
    jdbc.update("INSERT INTO department (id, code, name) VALUES (?, ?, ?)", id, code, name);
  }

  private void insertAccount(UUID id, String username, String roleCode) {
    jdbc.update(
        "INSERT INTO user_account (id, username, username_normalized, password_hash, status) "
            + "VALUES (?, ?, ?, ?, 'ACTIVE')",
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
