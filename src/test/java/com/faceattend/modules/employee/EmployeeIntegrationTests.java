package com.faceattend.modules.employee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.faceattend.identity.AuthService;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class EmployeeIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_employee_test")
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
  @Autowired private EmployeeService employeeService;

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
    adminUsername = "employee-admin-" + UUID.randomUUID();
    hrUsername = "employee-hr-" + UUID.randomUUID();
    managerUsername = "employee-manager-" + UUID.randomUUID();
    employeeUsername = "employee-user-" + UUID.randomUUID();

    jdbc.update(
        "INSERT INTO department (id, code, name) VALUES (?, ?, ?)",
        departmentA,
        "D-" + departmentA,
        "Department A");
    jdbc.update(
        "INSERT INTO department (id, code, name) VALUES (?, ?, ?)",
        departmentB,
        "D-" + departmentB,
        "Department B");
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
    jdbc.update("DELETE FROM department WHERE id IN (?, ?)", departmentA, departmentB);
  }

  @Test
  void hrCanCreateUpdateDeactivateAndReactivateEmployeeWithoutDeletingHistory() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    MvcResult created =
        mockMvc
            .perform(
                post("/api/v1/employees")
                    .header("Authorization", "Bearer " + hrToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(employeeBody("EMP-100", "Amina", "Njeri", departmentA, null)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.employeeNumber").value("EMP-100"))
            .andExpect(jsonPath("$.active").value(true))
            .andReturn();
    UUID employeeRecordId = employeeIdFrom(created);

    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeRecordId)
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(employeeBody("EMP-100", "Amina", "Wanjiku", departmentA, null)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.lastName").value("Wanjiku"));

    mockMvc
        .perform(
            post("/api/v1/employees/" + employeeRecordId + "/deactivate")
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(
            get("/api/v1/employees/" + employeeRecordId)
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.active").value(false));
    mockMvc
        .perform(
            post("/api/v1/employees/" + employeeRecordId + "/reactivate")
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(
            get("/api/v1/employees/" + employeeRecordId)
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.active").value(true));

    Integer events =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE target_id = ? AND event_type IN "
                + "('EMPLOYEE_CREATED', 'EMPLOYEE_UPDATED', 'EMPLOYEE_DEACTIVATED', 'EMPLOYEE_REACTIVATED')",
            Integer.class,
            employeeRecordId);
    assertEquals(4, events);
    Boolean stillExists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM employee WHERE id = ?)", Boolean.class, employeeRecordId);
    assertTrue(Boolean.TRUE.equals(stillExists));
  }

  @Test
  void employeeNumbersAreCaseInsensitiveAndInvalidRequestsAreRejected() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    mockMvc
        .perform(
            post("/api/v1/employees")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(employeeBody("EMP-200", "John", "Kamau", departmentA, null)))
        .andExpect(status().isCreated());
    mockMvc
        .perform(
            post("/api/v1/employees")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(employeeBody("emp-200", "Jane", "Achieng", departmentA, null)))
        .andExpect(status().isConflict());
    mockMvc
        .perform(
            post("/api/v1/employees")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"employeeNumber\":\"EMP-201\",\"firstName\":\" \","
                        + "\"lastName\":\"Valid\",\"departmentId\":\""
                        + departmentA
                        + "\",\"hireDate\":\"2024-01-15\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void departmentManagersAndEmployeesOnlyReadTheirAuthorizedEmployeeRecords() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    UUID managerEmployeeId =
        createEmployee(hrToken, "EMP-MGR", "Manager", "One", departmentA, managerId);
    UUID ownEmployeeId =
        createEmployee(hrToken, "EMP-SELF", "Employee", "One", departmentA, employeeId);
    UUID otherDepartmentEmployeeId =
        createEmployee(hrToken, "EMP-OTHER", "Other", "Person", departmentB, null);

    String managerToken = authService.login(managerUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/employees/" + managerEmployeeId)
                .header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            get("/api/v1/employees/" + otherDepartmentEmployeeId)
                .header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(get("/api/v1/employees?size=10").header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(2));

    String employeeToken = authService.login(employeeUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/employees/" + ownEmployeeId)
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            get("/api/v1/employees/" + managerEmployeeId)
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(get("/api/v1/employees").header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1));
    mockMvc
        .perform(
            get("/api/v1/employees?departmentId=" + departmentB)
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());
  }

  @Test
  void inactiveDepartmentsAreExcludedFromManagerScopedReads() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    UUID employeeRecordId =
        createEmployee(hrToken, "EMP-INACTIVE-DEPT", "Scoped", "Person", departmentA, null);
    String managerToken = authService.login(managerUsername, password).accessToken();
    jdbc.update("UPDATE department SET active = FALSE WHERE id = ?", departmentA);

    mockMvc
        .perform(get("/api/v1/employees").header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(0));
    mockMvc
        .perform(
            get("/api/v1/employees/" + employeeRecordId)
                .header("Authorization", "Bearer " + managerToken))
        .andExpect(status().isForbidden());
  }

  @Test
  void employeeListSupportsPaginationAndDepartmentFiltering() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    createEmployee(hrToken, "EMP-301", "First", "Person", departmentA, null);
    createEmployee(hrToken, "EMP-302", "Second", "Person", departmentA, null);
    createEmployee(hrToken, "EMP-303", "Third", "Person", departmentB, null);

    mockMvc
        .perform(
            get("/api/v1/employees?page=0&size=1").header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.totalElements").value(3))
        .andExpect(jsonPath("$.totalPages").value(3));
    mockMvc
        .perform(
            get("/api/v1/employees?departmentId=" + departmentA)
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(2));
  }

  @Test
  void employeeCannotCreateUpdateOrDeactivateEmployeeRecords() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    UUID employeeRecordId =
        createEmployee(hrToken, "EMP-401", "Own", "Profile", departmentA, employeeId);
    String employeeToken = authService.login(employeeUsername, password).accessToken();

    mockMvc
        .perform(
            post("/api/v1/employees")
                .header("Authorization", "Bearer " + employeeToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(employeeBody("EMP-402", "No", "Access", departmentA, null)))
        .andExpect(status().isForbidden());
    String managerToken = authService.login(managerUsername, password).accessToken();
    mockMvc
        .perform(
            post("/api/v1/employees")
                .header("Authorization", "Bearer " + managerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(employeeBody("EMP-403", "No", "Access", departmentA, null)))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeRecordId)
                .header("Authorization", "Bearer " + employeeToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(employeeBody("EMP-401", "Own", "Changed", departmentA, employeeId)))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            post("/api/v1/employees/" + employeeRecordId + "/deactivate")
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());
  }

  @Test
  void hrCanChangeEmploymentStatusAndReadEffectiveDatedHistory() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    UUID employeeRecordId =
        createEmployee(hrToken, "EMP-STATUS-01", "Grace", "Wanjiru", departmentA, null);

    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeRecordId + "/status")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ON_LEAVE\",\"reason\":\"Approved parental leave\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.employmentStatus").value("ON_LEAVE"))
        .andExpect(jsonPath("$.active").value(false));

    assertThrows(
        ResponseStatusException.class,
        () -> employeeService.requireActiveEmployee(employeeRecordId, "attendance"));

    mockMvc
        .perform(
            get("/api/v1/employees/" + employeeRecordId + "/status-history")
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].previousStatus").doesNotExist())
        .andExpect(jsonPath("$[0].newStatus").value("ACTIVE"))
        .andExpect(jsonPath("$[1].previousStatus").value("ACTIVE"))
        .andExpect(jsonPath("$[1].newStatus").value("ON_LEAVE"))
        .andExpect(jsonPath("$[1].reason").value("Approved parental leave"));

    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeRecordId + "/status")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\",\"reason\":\"Returned to work\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.active").value(true));

    employeeService.requireActiveEmployee(employeeRecordId, "attendance");

    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeRecordId + "/status")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"TERMINATED\",\"reason\":\"Employment ended\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.employmentStatus").value("TERMINATED"))
        .andExpect(jsonPath("$.active").value(false));

    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeRecordId + "/status")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\",\"reason\":\"Invalid reversal\"}"))
        .andExpect(status().isConflict());

    mockMvc
        .perform(
            get("/api/v1/employees/" + employeeRecordId)
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.employmentStatus").value("TERMINATED"));

    Integer historyRows =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM employee_status_history WHERE employee_id = ?",
            Integer.class,
            employeeRecordId);
    assertEquals(4, historyRows);
  }

  @Test
  void employeeCannotChangeEmploymentStatusAndBlankReasonsAreRejected() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    UUID employeeRecordId =
        createEmployee(hrToken, "EMP-STATUS-02", "Mary", "Akinyi", departmentA, employeeId);
    String employeeToken = authService.login(employeeUsername, password).accessToken();

    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeRecordId + "/status")
                .header("Authorization", "Bearer " + employeeToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"SUSPENDED\",\"reason\":\"Policy review\"}"))
        .andExpect(status().isForbidden());

    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeRecordId + "/status")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"SUSPENDED\",\"reason\":\"  \"}"))
        .andExpect(status().isBadRequest());
  }

  private UUID createEmployee(
      String hrToken,
      String employeeNumber,
      String firstName,
      String lastName,
      UUID departmentId,
      UUID userAccountId)
      throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post("/api/v1/employees")
                    .header("Authorization", "Bearer " + hrToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        employeeBody(
                            employeeNumber, firstName, lastName, departmentId, userAccountId)))
            .andExpect(status().isCreated())
            .andReturn();
    return employeeIdFrom(result);
  }

  private String employeeBody(
      String employeeNumber,
      String firstName,
      String lastName,
      UUID departmentId,
      UUID userAccountId) {
    String linkedAccount = userAccountId == null ? "null" : "\"" + userAccountId + "\"";
    return "{\"employeeNumber\":\""
        + employeeNumber
        + "\",\"firstName\":\""
        + firstName
        + "\",\"lastName\":\""
        + lastName
        + "\",\"workEmail\":null,\"phone\":null,\"departmentId\":\""
        + departmentId
        + "\",\"userAccountId\":"
        + linkedAccount
        + ",\"hireDate\":\"2024-01-15\"}";
  }

  private UUID employeeIdFrom(MvcResult result) throws Exception {
    Matcher matcher =
        Pattern.compile("\"id\":\"([0-9a-fA-F-]{36})\"")
            .matcher(result.getResponse().getContentAsString());
    org.junit.jupiter.api.Assertions.assertTrue(matcher.find());
    return UUID.fromString(matcher.group(1));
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
