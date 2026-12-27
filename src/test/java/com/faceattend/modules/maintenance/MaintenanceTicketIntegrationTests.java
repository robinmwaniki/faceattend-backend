package com.faceattend.modules.maintenance;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
class MaintenanceTicketIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_maintenance_test")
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

  private UUID hrId;
  private String hrUsername;
  private UUID employeeId;
  private String employeeUsername;
  private final String password = "Strong-test-password-123!";

  @BeforeEach
  void setUp() {
    hrId = UUID.randomUUID();
    hrUsername = "maintenance-hr-" + UUID.randomUUID();
    insertAccount(hrId, hrUsername, "HR_MANAGER");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("DELETE FROM maintenance_ticket");
    if (employeeId != null) {
      jdbc.update("DELETE FROM user_session WHERE user_id = ?", employeeId);
      jdbc.update("DELETE FROM user_role WHERE user_id = ?", employeeId);
      jdbc.update("DELETE FROM user_account WHERE id = ?", employeeId);
    }
    jdbc.update("DELETE FROM user_session WHERE user_id = ?", hrId);
    jdbc.update("DELETE FROM user_role WHERE user_id = ?", hrId);
    jdbc.update("DELETE FROM user_account WHERE id = ?", hrId);
  }

  @Test
  void hrCanCreateStartResolveAndCloseTicket() throws Exception {
    String token = authService.login(hrUsername, password).accessToken();
    String created =
        mockMvc
            .perform(
                post("/api/v1/admin/maintenance-tickets")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
{"title":"Camera offline","description":"Entrance camera is offline","priority":"HIGH"}
"""))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("OPEN"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String marker = "\"id\":\"";
    int start = created.indexOf(marker) + marker.length();
    UUID ticketId = UUID.fromString(created.substring(start, created.indexOf('"', start)));

    mockMvc
        .perform(
            post("/api/v1/admin/maintenance-tickets/" + ticketId + "/start")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

    mockMvc
        .perform(
            post("/api/v1/admin/maintenance-tickets/" + ticketId + "/resolve")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("RESOLVED"))
        .andExpect(jsonPath("$.resolvedByUserId").value(hrId.toString()));

    mockMvc
        .perform(
            post("/api/v1/admin/maintenance-tickets/" + ticketId + "/close")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("CLOSED"))
        .andExpect(jsonPath("$.closedAt").isNotEmpty());

    Integer auditEvents =
        jdbc.queryForObject(
            """
            SELECT COUNT(*) FROM audit_event
            WHERE actor_user_id = ? AND target_type = 'MAINTENANCE_TICKET' AND target_id = ?
            """,
            Integer.class,
            hrId,
            ticketId);
    assertEquals(4, auditEvents);
  }

  @Test
  void invalidTransitionAndInputAreRejected() throws Exception {
    String token = authService.login(hrUsername, password).accessToken();
    String created =
        mockMvc
            .perform(
                post("/api/v1/admin/maintenance-tickets")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
{"title":"Printer issue","description":"Printer will not start","priority":"NORMAL"}
"""))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String marker = "\"id\":\"";
    int start = created.indexOf(marker) + marker.length();
    UUID ticketId = UUID.fromString(created.substring(start, created.indexOf('"', start)));

    mockMvc
        .perform(
            post("/api/v1/admin/maintenance-tickets/" + ticketId + "/close")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isConflict());

    mockMvc
        .perform(
            put("/api/v1/admin/maintenance-tickets/" + ticketId)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"title":" ","description":"Invalid","priority":"LOW"}
                    """))
        .andExpect(status().isBadRequest());

    mockMvc
        .perform(
            get("/api/v1/admin/maintenance-tickets")
                .header("Authorization", "Bearer " + token)
                .param("status", "OPEN")
                .param("priority", "NORMAL"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1));
  }

  @Test
  void updateWithoutPriorityPreservesExistingPriority() throws Exception {
    String token = authService.login(hrUsername, password).accessToken();
    String created =
        mockMvc
            .perform(
                post("/api/v1/admin/maintenance-tickets")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
{"title":"Camera issue","description":"Entrance camera is offline","priority":"CRITICAL"}
"""))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String marker = "\"id\":\"";
    int start = created.indexOf(marker) + marker.length();
    UUID ticketId = UUID.fromString(created.substring(start, created.indexOf('"', start)));

    mockMvc
        .perform(
            put("/api/v1/admin/maintenance-tickets/" + ticketId)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"title":"Camera issue updated","description":"Camera needs inspection"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.priority").value("CRITICAL"))
        .andExpect(jsonPath("$.title").value("Camera issue updated"));
  }

  @Test
  void unauthenticatedTicketCreationIsRejected() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/admin/maintenance-tickets")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
{"title":"Network issue","description":"Switch is offline","priority":"CRITICAL"}
"""))
        .andExpect(status().isUnauthorized());
  }


  @Test
  void employeeRoleCannotListOrCreateMaintenanceTickets() throws Exception {
    employeeId = UUID.randomUUID();
    employeeUsername = "maintenance-employee-" + UUID.randomUUID();
    insertAccount(employeeId, employeeUsername, "EMPLOYEE");
    String token = authService.login(employeeUsername, password).accessToken();

    mockMvc
        .perform(
            get("/api/v1/admin/maintenance-tickets")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isForbidden());

    mockMvc
        .perform(
            post("/api/v1/admin/maintenance-tickets")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"title":"Unauthorized ticket","description":"Employee must not create tickets","priority":"NORMAL"}
                    """))
        .andExpect(status().isForbidden());
  }

  private void insertAccount(UUID accountId, String username, String role) {
    jdbc.update(
        """
        INSERT INTO user_account (
          id, username, username_normalized, password_hash, status,
          failed_login_attempts
        ) VALUES (?, ?, ?, ?, 'ACTIVE', 0)
        """,
        accountId,
        username,
        username,
        passwordEncoder.encode(password));
    UUID roleId = jdbc.queryForObject("SELECT id FROM role WHERE code = ?", UUID.class, role);
    jdbc.update(
        "INSERT INTO user_role (user_id, role_id, assigned_by_user_id) VALUES (?, ?, NULL)",
        accountId,
        roleId);
  }
}
