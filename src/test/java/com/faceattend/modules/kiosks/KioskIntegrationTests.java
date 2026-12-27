package com.faceattend.modules.kiosks;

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
class KioskIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_kiosk_test")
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
  private String adminUsername;
  private String hrUsername;
  private final String password = "Strong-test-password-123!";

  @BeforeEach
  void setUp() {
    adminId = UUID.randomUUID();
    hrId = UUID.randomUUID();
    adminUsername = "kiosk-admin-" + UUID.randomUUID();
    hrUsername = "kiosk-hr-" + UUID.randomUUID();
    insertAccount(adminId, adminUsername, "SUPER_ADMIN");
    insertAccount(hrId, hrUsername, "HR_MANAGER");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("DELETE FROM kiosk_credential");
    jdbc.update("DELETE FROM kiosk");
    jdbc.update("DELETE FROM user_session WHERE user_id IN (?, ?)", adminId, hrId);
    jdbc.update("DELETE FROM user_role WHERE user_id IN (?, ?)", adminId, hrId);
    jdbc.update("DELETE FROM user_account WHERE id IN (?, ?)", adminId, hrId);
  }

  @Test
  void superAdminCanRegisterAndManageKioskLifecycle() throws Exception {
    String token = authService.login(adminUsername, password).accessToken();
    String created =
        mockMvc
            .perform(
                post("/api/v1/kiosks")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"deviceId":"kiosk-001","name":"Reception","location":"Main entrance"}
                        """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.deviceId").value("KIOSK-001"))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String kioskId =
        created.substring(
            created.indexOf("\"id\":\"") + 6,
            created.indexOf("\"", created.indexOf("\"id\":\"") + 6));

    mockMvc
        .perform(
            post("/api/v1/kiosks")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"deviceId":"kiosk-001","name":"Duplicate","location":"Other"}
                    """))
        .andExpect(status().isConflict());

    mockMvc
        .perform(
            post("/api/v1/kiosks/" + kioskId + "/activate")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    mockMvc
        .perform(
            post("/api/v1/kiosks/" + kioskId + "/suspend")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUSPENDED"));

    mockMvc
        .perform(
            post("/api/v1/kiosks/" + kioskId + "/reactivate")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    mockMvc
        .perform(
            post("/api/v1/kiosks/" + kioskId + "/revoke")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("REVOKED"))
        .andExpect(jsonPath("$.revokedAt").isNotEmpty());

    mockMvc
        .perform(
            put("/api/v1/kiosks/" + kioskId)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"deviceId":"KIOSK-001","name":"Should not update","location":"Nowhere"}
                    """))
        .andExpect(status().isConflict());
  }

  @Test
  void hrAndUnauthenticatedUsersCannotManageKiosks() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    mockMvc
        .perform(
            post("/api/v1/kiosks")
                .header("Authorization", "Bearer " + hrToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"deviceId":"KIOSK-002","name":"HR kiosk","location":"Lobby"}
                    """))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            post("/api/v1/kiosks")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"deviceId":"KIOSK-003","name":"Anonymous","location":"Lobby"}
                    """))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void malformedKioskAndInvalidLifecycleTransitionsAreRejected() throws Exception {
    String token = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            post("/api/v1/kiosks")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"deviceId":" ","name":"Reception","location":"Lobby"}
                    """))
        .andExpect(status().isBadRequest());

    String created =
        mockMvc
            .perform(
                post("/api/v1/kiosks")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"deviceId":"KIOSK-004","name":"Reception","location":"Lobby"}
                        """))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String kioskId =
        created.substring(
            created.indexOf("\"id\":\"") + 6,
            created.indexOf("\"", created.indexOf("\"id\":\"") + 6));

    mockMvc
        .perform(
            post("/api/v1/kiosks/" + kioskId + "/reactivate")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isConflict());

    mockMvc
        .perform(get("/api/v1/kiosks/" + kioskId).header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("PENDING"));
  }

  @Test
  void onlySuperAdminCanReadKioskFleetMetrics() throws Exception {
    UUID recentKioskId = UUID.randomUUID();
    UUID staleKioskId = UUID.randomUUID();
    UUID pendingKioskId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO kiosk (
          id, device_id, name, location, status, activated_at, last_seen_at
        ) VALUES (?, ?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
        """,
        recentKioskId,
        "METRIC-RECENT",
        "Recent kiosk",
        "Test lobby");
    jdbc.update(
        """
INSERT INTO kiosk (
  id, device_id, name, location, status, activated_at, last_seen_at
) VALUES (?, ?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP - INTERVAL '10 minutes')
""",
        staleKioskId,
        "METRIC-STALE",
        "Stale kiosk",
        "Test lobby");
    jdbc.update(
        """
        INSERT INTO kiosk (id, device_id, name, location, status)
        VALUES (?, ?, ?, ?, 'PENDING')
        """,
        pendingKioskId,
        "METRIC-PENDING",
        "Pending kiosk",
        "Test lobby");

    String adminToken = authService.login(adminUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/kiosks/" + recentKioskId).header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stale").value(false));
    mockMvc
        .perform(
            get("/api/v1/kiosks/" + staleKioskId).header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stale").value(true));

    mockMvc
        .perform(
            get("/actuator/metrics/faceattend.kiosks.active")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("faceattend.kiosks.active"))
        .andExpect(jsonPath("$.measurements[0].value").value(2.0));
    mockMvc
        .perform(
            get("/actuator/metrics/faceattend.kiosks.stale")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("faceattend.kiosks.stale"))
        .andExpect(jsonPath("$.measurements[0].value").value(1.0));

    String hrToken = authService.login(hrUsername, password).accessToken();
    mockMvc
        .perform(
            get("/actuator/metrics/faceattend.kiosks.active")
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isForbidden());
  }

  @Test
  void superAdminCanListCredentialMetadataButSecretIsReturnedOnlyOnIssueOrRotate()
      throws Exception {
    String token = authService.login(adminUsername, password).accessToken();
    String created =
        mockMvc
            .perform(
                post("/api/v1/kiosks")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"deviceId":"CREDENTIAL-01","name":"Credential kiosk","location":"Lobby"}
                        """))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String kioskId =
        created.substring(
            created.indexOf("\"id\":\"") + 6,
            created.indexOf("\"", created.indexOf("\"id\":\"") + 6));

    String issued =
        mockMvc
            .perform(
                post("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                    .header("Authorization", "Bearer " + token))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.secret").isNotEmpty())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String credentialId =
        issued.substring(
            issued.indexOf("\"credentialId\":\"") + 16,
            issued.indexOf("\"", issued.indexOf("\"credentialId\":\"") + 16));

    mockMvc
        .perform(
            get("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].credentialId").value(credentialId))
        .andExpect(jsonPath("$[0].active").value(true))
        .andExpect(jsonPath("$[0].secret").doesNotExist());

    String rotated =
        mockMvc
            .perform(
                post("/api/v1/admin/kiosks/" + kioskId + "/credentials/" + credentialId + "/rotate")
                    .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.secret").isNotEmpty())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String newCredentialId =
        rotated.substring(
            rotated.indexOf("\"credentialId\":\"") + 16,
            rotated.indexOf("\"", rotated.indexOf("\"credentialId\":\"") + 16));

    mockMvc
        .perform(
            get("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].credentialId").value(newCredentialId))
        .andExpect(jsonPath("$[0].active").value(true))
        .andExpect(jsonPath("$[1].credentialId").value(credentialId))
        .andExpect(jsonPath("$[1].active").value(false))
        .andExpect(jsonPath("$[1].revokedAt").isNotEmpty());

    mockMvc
        .perform(
            post(
                    "/api/v1/admin/kiosks/"
                        + kioskId
                        + "/credentials/"
                        + newCredentialId
                        + "/revoke")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isNoContent());

    mockMvc
        .perform(
            get("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                .header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].active").value(false))
        .andExpect(jsonPath("$[1].active").value(false));

    Integer auditEvents =
        jdbc.queryForObject(
            """
            SELECT COUNT(*)
            FROM audit_event
            WHERE actor_user_id = ?
              AND target_type = 'KIOSK'
              AND target_id = ?
              AND event_type IN (
                'KIOSK_CREDENTIAL_ISSUED',
                'KIOSK_CREDENTIAL_ROTATED',
                'KIOSK_CREDENTIAL_REVOKED'
              )
            """,
            Integer.class,
            adminId,
            UUID.fromString(kioskId));
    org.assertj.core.api.Assertions.assertThat(auditEvents).isEqualTo(3);

    String hrToken = authService.login(hrUsername, password).accessToken();
    mockMvc
        .perform(
            get("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                .header("Authorization", "Bearer " + hrToken))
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
