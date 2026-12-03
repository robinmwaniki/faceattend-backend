package com.faceattend.employee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class EmployeeLifecycleIntegrationTests {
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

  private final UUID userId = UUID.randomUUID();
  private final UUID departmentId = UUID.randomUUID();
  private final String username = "employee-hr-" + UUID.randomUUID();
  private final String password = "Strong-test-password-123!";
  private String bearerToken;

  @BeforeEach
  void setUp() throws Exception {
    jdbc.update("INSERT INTO department (id, code, name) VALUES (?, ?, ?)",
        departmentId, "D-" + departmentId.toString().substring(0, 8), "Test Department");
    jdbc.update(
        "INSERT INTO user_account (id, username, username_normalized, password_hash, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
        userId, username, username.toLowerCase(java.util.Locale.ROOT), passwordEncoder.encode(password));
    jdbc.update("INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM role WHERE code = 'HR_MANAGER'", userId);
    MvcResult login = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
        .andExpect(status().isOk()).andReturn();
    Matcher matcher = Pattern.compile("\"accessToken\":\"([^\"]+)\"")
        .matcher(login.getResponse().getContentAsString());
    assertTrue(matcher.find());
    bearerToken = matcher.group(1);
  }

  @AfterEach
  void tearDown() {
    jdbc.update("DELETE FROM employee WHERE department_id = ?", departmentId);
    jdbc.update("DELETE FROM user_session WHERE user_id = ?", userId);
    jdbc.update("DELETE FROM user_role WHERE user_id = ?", userId);
    jdbc.update("DELETE FROM user_account WHERE id = ?", userId);
    jdbc.update("DELETE FROM department WHERE id = ?", departmentId);
  }

  @Test
  void createsAndSearchesEmployeeWithPagination() throws Exception {
    String payload = employeePayload("EMP-" + UUID.randomUUID().toString().substring(0, 8));
    mockMvc.perform(post("/api/v1/employees").header("Authorization", "Bearer " + bearerToken)
        .contentType(MediaType.APPLICATION_JSON).content(payload))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.employmentStatus").value("ACTIVE"))
        .andExpect(jsonPath("$.departmentId").value(departmentId.toString()));

    mockMvc.perform(get("/api/v1/employees").header("Authorization", "Bearer " + bearerToken)
        .param("departmentId", departmentId.toString()).param("page", "0").param("size", "10"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].firstName").value("Amina"));
  }

  @Test
  void duplicateEmployeeNumberReturnsConflict() throws Exception {
    String number = "DUP-" + UUID.randomUUID().toString().substring(0, 8);
    mockMvc.perform(post("/api/v1/employees").header("Authorization", "Bearer " + bearerToken)
        .contentType(MediaType.APPLICATION_JSON).content(employeePayload(number)))
        .andExpect(status().isCreated());
    mockMvc.perform(post("/api/v1/employees").header("Authorization", "Bearer " + bearerToken)
        .contentType(MediaType.APPLICATION_JSON).content(employeePayload(number.toLowerCase(java.util.Locale.ROOT))))
        .andExpect(status().isConflict());
  }

  @Test
  void employeeCanBeDeactivatedAndReactivatedWithoutDeletion() throws Exception {
    MvcResult created = mockMvc.perform(post("/api/v1/employees").header("Authorization", "Bearer " + bearerToken)
        .contentType(MediaType.APPLICATION_JSON).content(employeePayload("LIFE-" + UUID.randomUUID().toString().substring(0, 8))))
        .andExpect(status().isCreated()).andReturn();
    Matcher matcher = Pattern.compile("\"id\":\"([^\"]+)\"")
        .matcher(created.getResponse().getContentAsString());
    assertTrue(matcher.find());
    String employeeId = matcher.group(1);

    mockMvc.perform(patch("/api/v1/employees/" + employeeId + "/deactivate")
        .header("Authorization", "Bearer " + bearerToken)).andExpect(status().isNoContent());
    String inactive = jdbc.queryForObject("SELECT employment_status FROM employee WHERE id = ?",
        String.class, UUID.fromString(employeeId));
    assertEquals("INACTIVE", inactive);

    mockMvc.perform(patch("/api/v1/employees/" + employeeId + "/reactivate")
        .header("Authorization", "Bearer " + bearerToken)).andExpect(status().isNoContent());
    String active = jdbc.queryForObject("SELECT employment_status FROM employee WHERE id = ?",
        String.class, UUID.fromString(employeeId));
    assertEquals("ACTIVE", active);
  }

  @Test
  void invalidPaginationIsRejected() throws Exception {
    mockMvc.perform(get("/api/v1/employees").header("Authorization", "Bearer " + bearerToken)
        .param("page", "-1")).andExpect(status().isBadRequest());
  }

  private String employeePayload(String number) {
    return "{\"employeeNumber\":\"" + number + "\",\"firstName\":\"Amina\","
        + "\"lastName\":\"Otieno\",\"workEmail\":\"amina@example.org\","
        + "\"departmentId\":\"" + departmentId + "\",\"hiredAt\":\"2026-12-01\"}";
  }
}
