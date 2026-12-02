package com.faceattend.modules.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.faceattend.identity.AuthService;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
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
class AuditEventIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_audit_test")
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
  @Autowired private AuditEventService auditEventService;

  private UUID adminId;
  private UUID employeeId;
  private String adminUsername;
  private String employeeUsername;
  private final String password = "Strong-test-password-123!";

  @BeforeEach
  void setUp() {
    adminId = UUID.randomUUID();
    employeeId = UUID.randomUUID();
    adminUsername = "audit-admin-" + UUID.randomUUID();
    employeeUsername = "audit-employee-" + UUID.randomUUID();
    insertAccount(adminId, adminUsername, "SUPER_ADMIN");
    insertAccount(employeeId, employeeUsername, "EMPLOYEE");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update(
        "DELETE FROM access_control_audit WHERE actor_user_id IN (?, ?) OR target_user_id IN (?, ?)",
        adminId,
        employeeId,
        adminId,
        employeeId);
    jdbc.update("DELETE FROM user_session WHERE user_id IN (?, ?)", adminId, employeeId);
    jdbc.update("DELETE FROM user_role WHERE user_id IN (?, ?)", adminId, employeeId);
    jdbc.update("DELETE FROM user_account WHERE id IN (?, ?)", adminId, employeeId);
  }

  @Test
  void recordsCorrelationAndBuildsAValidHashChain() {
    String correlationId = "audit-test-" + UUID.randomUUID();
    MDC.put("correlationId", correlationId);
    UUID eventId;
    try {
      eventId =
          auditEventService.record(
              adminId, "EMPLOYEE_PROFILE_VIEWED", "USER_ACCOUNT", employeeId, "SUCCESS");
    } finally {
      MDC.remove("correlationId");
    }

    String storedCorrelation =
        jdbc.queryForObject(
            "SELECT correlation_id FROM audit_event WHERE id = ?", String.class, eventId);
    assertEquals(correlationId, storedCorrelation);
    assertTrue(auditEventService.verifyIntegrity().valid());
  }

  @Test
  void databaseRejectsAuditEventUpdatesAndDeletes() {
    UUID eventId =
        auditEventService.record(
            adminId, "SECURITY_POLICY_CHECKED", "USER_ACCOUNT", employeeId, "SUCCESS");

    assertThrows(
        DataAccessException.class,
        () -> jdbc.update("UPDATE audit_event SET outcome = 'FAILURE' WHERE id = ?", eventId));
    assertThrows(
        DataAccessException.class,
        () -> jdbc.update("DELETE FROM audit_event WHERE id = ?", eventId));
    assertTrue(auditEventService.verifyIntegrity().valid());
  }

  @Test
  void onlySuperAdminsCanReadAndVerifyAuditEvents() throws Exception {
    String employeeToken = authService.login(employeeUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/audit-events")
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());

    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/audit-events")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            get("/api/v1/admin/audit-events/integrity")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.valid").value(true));
  }

  @Test
  void roleAdministrationAppendsToTheGeneralAuditChain() throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/roles/HR_MANAGER")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isNoContent());

    Integer recorded =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE actor_user_id = ? AND target_id = ? AND event_type = 'ROLE_GRANTED'",
            Integer.class,
            adminId,
            employeeId);
    assertEquals(1, recorded);
    assertTrue(auditEventService.verifyIntegrity().valid());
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
