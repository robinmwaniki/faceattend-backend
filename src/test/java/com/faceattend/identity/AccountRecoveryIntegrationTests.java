package com.faceattend.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
class AccountRecoveryIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_recovery_test")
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
  @Autowired private TokenSupport tokens;

  private UUID adminId;
  private UUID employeeId;
  private String adminUsername;
  private String employeeUsername;
  private final String adminPassword = "Strong-admin-password-123!";
  private final String employeePassword = "Strong-employee-password-123!";

  @BeforeEach
  void setUp() {
    adminId = UUID.randomUUID();
    employeeId = UUID.randomUUID();
    adminUsername = "recovery-admin-" + UUID.randomUUID();
    employeeUsername = "recovery-employee-" + UUID.randomUUID();
    insertAccount(adminId, adminUsername, adminPassword, "SUPER_ADMIN", "ACTIVE");
    insertAccount(employeeId, employeeUsername, employeePassword, "EMPLOYEE", "ACTIVE");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("DELETE FROM account_recovery_token WHERE user_id IN (?, ?)", adminId, employeeId);
    jdbc.update("DELETE FROM user_session WHERE user_id IN (?, ?)", adminId, employeeId);
    jdbc.update("DELETE FROM user_role WHERE user_id IN (?, ?)", adminId, employeeId);
    jdbc.update("DELETE FROM user_account WHERE id IN (?, ?)", adminId, employeeId);
  }

  @Test
  void passwordResetConsumesTokenAndRevokesEveryExistingSession() throws Exception {
    String adminToken = authService.login(adminUsername, adminPassword).accessToken();
    MvcResult issued =
        mockMvc
            .perform(
                post("/api/v1/admin/users/" + employeeId + "/recovery-tokens")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.expiresAt").exists())
            .andReturn();
    String recoveryToken = recoveryTokenFrom(issued);
    String storedHash =
        jdbc.queryForObject(
            "SELECT token_hash FROM account_recovery_token WHERE user_id = ?",
            String.class,
            employeeId);
    assertNotEquals(recoveryToken, storedHash);
    assertEquals(tokens.hash(recoveryToken), storedHash);

    String oldAccessToken = authService.login(employeeUsername, employeePassword).accessToken();
    String newPassword = "New-secure-password-456!";
    mockMvc
        .perform(
            post("/api/v1/auth/password-reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content(resetBody(recoveryToken, newPassword)))
        .andExpect(status().isNoContent());

    Integer activeSessions =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM user_session WHERE user_id = ? AND revoked_at IS NULL",
            Integer.class,
            employeeId);
    assertEquals(0, activeSessions);
    mockMvc
        .perform(
            post("/api/v1/auth/password-reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content(resetBody(recoveryToken, newPassword)))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginBody(employeeUsername, employeePassword)))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginBody(employeeUsername, newPassword)))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                    "/api/v1/auth/me")
                .header("Authorization", "Bearer " + oldAccessToken))
        .andExpect(status().isUnauthorized());

    Integer resetEvents =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE target_id = ? AND event_type = 'PASSWORD_RESET'",
            Integer.class,
            employeeId);
    assertEquals(1, resetEvents);
  }

  @Test
  void issuingANewTokenInvalidatesThePreviousToken() throws Exception {
    String adminToken = authService.login(adminUsername, adminPassword).accessToken();
    MvcResult firstIssue =
        mockMvc
            .perform(
                post("/api/v1/admin/users/" + employeeId + "/recovery-tokens")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andReturn();
    String firstToken = recoveryTokenFrom(firstIssue);
    MvcResult secondIssue =
        mockMvc
            .perform(
                post("/api/v1/admin/users/" + employeeId + "/recovery-tokens")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andReturn();
    String secondToken = recoveryTokenFrom(secondIssue);

    mockMvc
        .perform(
            post("/api/v1/auth/password-reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content(resetBody(firstToken, "First-new-password-456!")))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/v1/auth/password-reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content(resetBody(secondToken, "Second-new-password-456!")))
        .andExpect(status().isNoContent());
  }

  @Test
  void recoveryTokenExpiresAndCannotBeUsed() throws Exception {
    String adminToken = authService.login(adminUsername, adminPassword).accessToken();
    MvcResult issued =
        mockMvc
            .perform(
                post("/api/v1/admin/users/" + employeeId + "/recovery-tokens")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andReturn();
    String recoveryToken = recoveryTokenFrom(issued);
    jdbc.update(
        """
        UPDATE account_recovery_token
        SET expires_at = created_at + INTERVAL '1 microsecond'
        WHERE token_hash = ?
        """,
        tokens.hash(recoveryToken));

    mockMvc
        .perform(
            post("/api/v1/auth/password-reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content(resetBody(recoveryToken, "New-secure-password-456!")))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void recoveryTokenIssuanceIsLimitedToThreePerAccountPerHour() throws Exception {
    String adminToken = authService.login(adminUsername, adminPassword).accessToken();
    for (int attempt = 0; attempt < 3; attempt++) {
      mockMvc
          .perform(
              post("/api/v1/admin/users/" + employeeId + "/recovery-tokens")
                  .header("Authorization", "Bearer " + adminToken))
          .andExpect(status().isCreated());
    }
    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/recovery-tokens")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isTooManyRequests());

    Integer issued =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM account_recovery_token WHERE user_id = ?",
            Integer.class,
            employeeId);
    assertEquals(3, issued);
  }

  @Test
  void employeeCannotIssueTokensRevokeSessionsOrUnlockAccounts() throws Exception {
    String employeeToken = authService.login(employeeUsername, employeePassword).accessToken();
    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/recovery-tokens")
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/sessions/revoke")
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/unlock")
                .header("Authorization", "Bearer " + employeeToken))
        .andExpect(status().isForbidden());
  }

  @Test
  void superAdminCanRevokeSessionsAndExplicitlyUnlockAnAccount() throws Exception {
    jdbc.update(
        "UPDATE user_account SET status = 'LOCKED', failed_login_attempts = 5, "
            + "locked_until = CURRENT_TIMESTAMP + INTERVAL '15 minutes' WHERE id = ?",
        employeeId);
    String sessionToken = tokens.newToken();
    jdbc.update(
        """
        INSERT INTO user_session (user_id, token_hash, expires_at)
        VALUES (?, ?, CURRENT_TIMESTAMP + INTERVAL '15 minutes')
        """,
        employeeId,
        tokens.hash(sessionToken));

    String adminToken = authService.login(adminUsername, adminPassword).accessToken();
    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/sessions/revoke")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.revokedSessions").value(1));
    mockMvc
        .perform(
            post("/api/v1/admin/users/" + employeeId + "/unlock")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isNoContent());

    String statusValue =
        jdbc.queryForObject(
            "SELECT status FROM user_account WHERE id = ?", String.class, employeeId);
    Integer failedAttempts =
        jdbc.queryForObject(
            "SELECT failed_login_attempts FROM user_account WHERE id = ?",
            Integer.class,
            employeeId);
    java.sql.Timestamp lockedUntil =
        jdbc.queryForObject(
            "SELECT locked_until FROM user_account WHERE id = ?",
            java.sql.Timestamp.class,
            employeeId);
    java.sql.Timestamp revokedAt =
        jdbc.queryForObject(
            "SELECT revoked_at FROM user_session WHERE token_hash = ?",
            java.sql.Timestamp.class,
            tokens.hash(sessionToken));
    assertEquals("ACTIVE", statusValue);
    assertEquals(0, failedAttempts);
    org.junit.jupiter.api.Assertions.assertNull(lockedUntil);
    assertNotNull(revokedAt);
  }

  private void insertAccount(
      UUID id, String username, String password, String roleCode, String status) {
    jdbc.update(
        "INSERT INTO user_account (id, username, username_normalized, password_hash, status) "
            + "VALUES (?, ?, ?, ?, ?)",
        id,
        username,
        username.toLowerCase(java.util.Locale.ROOT),
        passwordEncoder.encode(password),
        status);
    jdbc.update(
        "INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM role WHERE code = ?",
        id,
        roleCode);
  }

  private String recoveryTokenFrom(MvcResult result) throws Exception {
    Matcher matcher =
        Pattern.compile("\"token\":\"([^\"]+)\"")
            .matcher(result.getResponse().getContentAsString());
    org.junit.jupiter.api.Assertions.assertTrue(matcher.find());
    return matcher.group(1);
  }

  private String resetBody(String token, String newPassword) {
    return "{\"token\":\"" + token + "\",\"newPassword\":\"" + newPassword + "\"}";
  }

  private String loginBody(String username, String password) {
    return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
  }
}
