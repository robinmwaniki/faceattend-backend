package com.faceattend.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
class AuthenticationIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_auth_test")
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
  @Autowired private TokenSupport tokenSupport;

  private final UUID userId = UUID.randomUUID();
  private final String username = "auth-test-" + UUID.randomUUID();
  private final String password = "Strong-test-password-123!";

  @BeforeEach
  void createActiveAccount() {
    jdbc.update(
        "INSERT INTO user_account (id, username, username_normalized, password_hash, status) "
            + "VALUES (?, ?, ?, ?, 'ACTIVE')",
        userId,
        username,
        username.toLowerCase(java.util.Locale.ROOT),
        passwordEncoder.encode(password));
    jdbc.update(
        "INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM role WHERE code = 'EMPLOYEE'",
        userId);
  }

  @AfterEach
  void removeTestAccount() {
    jdbc.update("DELETE FROM user_session WHERE user_id = ?", userId);
    jdbc.update("DELETE FROM user_role WHERE user_id = ?", userId);
    jdbc.update("DELETE FROM user_account WHERE id = ?", userId);
  }

  @Test
  void loginMeRefreshAndLogoutEnforceSessionLifecycle() throws Exception {
    MvcResult login =
        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.roles[0]").value("EMPLOYEE"))
            .andReturn();

    String firstToken = tokenFrom(login);
    mockMvc
        .perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + firstToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.username").value(username));

    MvcResult refreshed =
        mockMvc
            .perform(
                post("/api/v1/auth/refresh")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"token\":\"" + firstToken + "\"}"))
            .andExpect(status().isOk())
            .andReturn();
    String secondToken = tokenFrom(refreshed);

    mockMvc
        .perform(
            post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + firstToken + "\"}"))
        .andExpect(status().isUnauthorized());

    mockMvc
        .perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + firstToken))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + secondToken))
        .andExpect(status().isOk());

    mockMvc
        .perform(delete("/api/v1/auth/logout").header("Authorization", "Bearer " + secondToken))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + secondToken))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void repeatedInvalidPasswordsLockAccount() throws Exception {
    for (int attempt = 0; attempt < 5; attempt++) {
      mockMvc
          .perform(
              post("/api/v1/auth/login")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"username\":\"" + username + "\",\"password\":\"incorrect\"}"))
          .andExpect(status().isUnauthorized());
    }
    Integer attempts =
        jdbc.queryForObject(
            "SELECT failed_login_attempts FROM user_account WHERE id = ?", Integer.class, userId);
    String accountStatus =
        jdbc.queryForObject("SELECT status FROM user_account WHERE id = ?", String.class, userId);
    java.sql.Timestamp lockedUntil =
        jdbc.queryForObject(
            "SELECT locked_until FROM user_account WHERE id = ?", java.sql.Timestamp.class, userId);
    org.junit.jupiter.api.Assertions.assertEquals(5, attempts);
    org.junit.jupiter.api.Assertions.assertEquals("ACTIVE", accountStatus);
    org.junit.jupiter.api.Assertions.assertNotNull(lockedUntil);
  }

  @Test
  void storesOnlyTokenVerifierAndRejectsExpiredSessions() throws Exception {
    MvcResult login =
        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk())
            .andReturn();

    String rawToken = tokenFrom(login);
    String storedVerifier =
        jdbc.queryForObject(
            "SELECT token_hash FROM user_session WHERE user_id = ?", String.class, userId);
    org.junit.jupiter.api.Assertions.assertEquals(tokenSupport.hash(rawToken), storedVerifier);
    org.junit.jupiter.api.Assertions.assertNotEquals(rawToken, storedVerifier);

    jdbc.update(
        "UPDATE user_session SET created_at = CURRENT_TIMESTAMP - INTERVAL '2 seconds', expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second' "
            + "WHERE user_id = ?",
        userId);

    mockMvc
        .perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + rawToken))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + rawToken + "\"}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void successfulLoginAfterTemporaryLockoutExpiryResetsFailureCounter() throws Exception {
    jdbc.update(
        "UPDATE user_account SET failed_login_attempts = 5, "
            + "locked_until = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE id = ?",
        userId);

    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
        .andExpect(status().isOk());

    Integer attempts =
        jdbc.queryForObject(
            "SELECT failed_login_attempts FROM user_account WHERE id = ?", Integer.class, userId);
    java.sql.Timestamp lockedUntil =
        jdbc.queryForObject(
            "SELECT locked_until FROM user_account WHERE id = ?", java.sql.Timestamp.class, userId);
    org.junit.jupiter.api.Assertions.assertEquals(0, attempts);
    org.junit.jupiter.api.Assertions.assertNull(lockedUntil);
  }

  @Test
  void expiredTemporaryLockoutDoesNotReactivateAdministrativelyLockedAccount() throws Exception {
    jdbc.update(
        "UPDATE user_account SET status = 'LOCKED', "
            + "locked_until = CURRENT_TIMESTAMP - INTERVAL '1 minute' WHERE id = ?",
        userId);

    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
        .andExpect(status().isUnauthorized());

    String accountStatus =
        jdbc.queryForObject("SELECT status FROM user_account WHERE id = ?", String.class, userId);
    org.junit.jupiter.api.Assertions.assertEquals("LOCKED", accountStatus);
  }

  @Test
  void loginSuccessAndFailureAreRecordedInTamperEvidentAuditTrail() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\\"username\\":\\"" + username + "\\",\\"password\\":\\"incorrect\\"}"))
        .andExpect(status().isUnauthorized());

    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\\"username\\":\\"" + username + "\\",\\"password\\":\\"" + password + "\\"}"))
        .andExpect(status().isOk());

    Integer denied =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE actor_user_id = ? "
                + "AND event_type = 'AUTH_LOGIN_FAILED' AND outcome = 'DENIED'",
            Integer.class,
            userId);
    Integer succeeded =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE actor_user_id = ? "
                + "AND event_type = 'AUTH_LOGIN_SUCCEEDED' AND outcome = 'SUCCESS'",
            Integer.class,
            userId);
    org.junit.jupiter.api.Assertions.assertEquals(1, denied);
    org.junit.jupiter.api.Assertions.assertEquals(1, succeeded);
  }

  private String tokenFrom(MvcResult result) throws Exception {
    Matcher matcher =
        Pattern.compile("\"accessToken\":\"([^\"]+)\"")
            .matcher(result.getResponse().getContentAsString());
    org.junit.jupiter.api.Assertions.assertTrue(matcher.find());
    return matcher.group(1);
  }
}
