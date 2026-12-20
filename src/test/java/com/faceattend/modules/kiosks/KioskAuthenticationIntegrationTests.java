package com.faceattend.modules.kiosks;

import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.CREDENTIAL_HEADER;
import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.DEVICE_HEADER;
import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.NONCE_HEADER;
import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.SECRET_HEADER;
import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.TIMESTAMP_HEADER;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.faceattend.identity.AuthService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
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
class KioskAuthenticationIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_kiosk_auth_test")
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
  private UUID kioskId;
  private String adminUsername;
  private final String password = "Strong-test-password-123!";

  @BeforeEach
  void setUp() {
    adminId = UUID.randomUUID();
    kioskId = UUID.randomUUID();
    adminUsername = "kiosk-auth-admin-" + UUID.randomUUID();
    insertAccount(adminId, adminUsername);
    jdbc.update(
        """
        INSERT INTO kiosk (
          id, device_id, name, location, status, activated_at
        ) VALUES (?, ?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP)
        """,
        kioskId,
        deviceId(),
        "Test kiosk",
        "Test lobby");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("DELETE FROM kiosk_request_nonce");
    jdbc.update("DELETE FROM kiosk_credential");
    jdbc.update("DELETE FROM kiosk");
    jdbc.update("DELETE FROM user_session WHERE user_id = ?", adminId);
    jdbc.update("DELETE FROM user_role WHERE user_id = ?", adminId);
    jdbc.update("DELETE FROM user_account WHERE id = ?", adminId);
  }

  @Test
  void activeKioskCanAuthenticateAndReplayIsRejected() throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    String issued =
        mockMvc
            .perform(
                post("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.credentialId").isNotEmpty())
            .andExpect(jsonPath("$.secret").isNotEmpty())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID credentialId = UUID.fromString(extractJsonString(issued, "credentialId"));
    String secret = extractJsonString(issued, "secret");
    String storedHash =
        jdbc.queryForObject(
            "SELECT secret_hash FROM kiosk_credential WHERE credential_id = ?",
            String.class,
            credentialId);
    org.junit.jupiter.api.Assertions.assertEquals(sha256(secret), storedHash);
    UUID nonce = UUID.randomUUID();
    String timestamp = Instant.now().toString();

    Integer credentialMatches =
        jdbc.queryForObject(
            """
            SELECT COUNT(*)
            FROM kiosk k
            JOIN kiosk_credential c ON c.kiosk_id = k.id
            WHERE upper(trim(k.device_id)) = ?
              AND c.credential_id = ?
              AND c.active = TRUE
              AND k.status = 'ACTIVE'
              AND c.revoked_at IS NULL
            """,
            Integer.class,
            deviceId(),
            credentialId);
    org.junit.jupiter.api.Assertions.assertEquals(1, credentialMatches);

    org.springframework.test.web.servlet.MvcResult first =
        mockMvc
            .perform(
                get("/api/v1/kiosk/session")
                    .header(DEVICE_HEADER, deviceId())
                    .header(CREDENTIAL_HEADER, credentialId.toString())
                    .header(SECRET_HEADER, secret)
                    .header(TIMESTAMP_HEADER, timestamp)
                    .header(NONCE_HEADER, nonce.toString()))
            .andReturn();
    Integer nonceRows =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk_request_nonce WHERE kiosk_id = ? AND nonce = ?",
            Integer.class,
            kioskId,
            nonce);
    org.junit.jupiter.api.Assertions.assertEquals(1, nonceRows);
    org.junit.jupiter.api.Assertions.assertEquals(200, first.getResponse().getStatus());

    UUID heartbeatNonce = UUID.randomUUID();
    mockMvc
        .perform(
            post("/api/v1/kiosk/heartbeat")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, credentialId.toString())
                .header(SECRET_HEADER, secret)
                .header(TIMESTAMP_HEADER, Instant.now().toString())
                .header(NONCE_HEADER, heartbeatNonce.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"softwareVersion\":\"1.2.3\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.kioskId").value(kioskId.toString()))
        .andExpect(jsonPath("$.softwareVersion").value("1.2.3"));

    UUID heartbeatWithoutVersionNonce = UUID.randomUUID();
    mockMvc
        .perform(
            post("/api/v1/kiosk/heartbeat")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, credentialId.toString())
                .header(SECRET_HEADER, secret)
                .header(TIMESTAMP_HEADER, Instant.now().toString())
                .header(NONCE_HEADER, heartbeatWithoutVersionNonce.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.softwareVersion").value("1.2.3"));

    mockMvc
        .perform(get("/api/v1/kiosks/" + kioskId).header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.lastSeenAt").isNotEmpty())
        .andExpect(jsonPath("$.softwareVersion").value("1.2.3"))
        .andExpect(jsonPath("$.stale").value(false));

    mockMvc
        .perform(
            get("/api/v1/kiosk/session")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, credentialId.toString())
                .header(SECRET_HEADER, secret)
                .header(TIMESTAMP_HEADER, timestamp)
                .header(NONCE_HEADER, nonce.toString()))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void revokedCredentialAndInactiveKioskAreRejected() throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    String issued =
        mockMvc
            .perform(
                post("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID credentialId = UUID.fromString(extractJsonString(issued, "credentialId"));
    String secret = extractJsonString(issued, "secret");

    mockMvc
        .perform(
            post("/api/v1/admin/kiosks/" + kioskId + "/credentials/" + credentialId + "/revoke")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isNoContent());

    mockMvc
        .perform(
            get("/api/v1/kiosk/session")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, credentialId.toString())
                .header(SECRET_HEADER, secret)
                .header(TIMESTAMP_HEADER, Instant.now().toString())
                .header(NONCE_HEADER, UUID.randomUUID().toString()))
        .andExpect(status().isUnauthorized());

    String secondIssued =
        mockMvc
            .perform(
                post("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID secondCredentialId = UUID.fromString(extractJsonString(secondIssued, "credentialId"));
    String secondSecret = extractJsonString(secondIssued, "secret");

    jdbc.update(
        "UPDATE kiosk SET status = 'SUSPENDED', suspended_at = CURRENT_TIMESTAMP WHERE id = ?",
        kioskId);
    mockMvc
        .perform(
            get("/api/v1/kiosk/session")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, secondCredentialId.toString())
                .header(SECRET_HEADER, secondSecret)
                .header(TIMESTAMP_HEADER, Instant.now().toString())
                .header(NONCE_HEADER, UUID.randomUUID().toString()))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void missingKioskHeadersAndMalformedRequestTimeAreRejected() throws Exception {
    mockMvc.perform(get("/api/v1/kiosk/session")).andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            get("/api/v1/kiosk/session")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, UUID.randomUUID().toString())
                .header(SECRET_HEADER, "wrong-secret")
                .header(TIMESTAMP_HEADER, "not-a-timestamp")
                .header(NONCE_HEADER, UUID.randomUUID().toString()))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void credentialRotationRevokesOldCredentialAndReturnsReplacement() throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    String issued =
        mockMvc
            .perform(
                post("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID oldCredentialId = UUID.fromString(extractJsonString(issued, "credentialId"));
    String oldSecret = extractJsonString(issued, "secret");

    String rotated =
        mockMvc
            .perform(
                post("/api/v1/admin/kiosks/"
                        + kioskId
                        + "/credentials/"
                        + oldCredentialId
                        + "/rotate")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.credentialId").isNotEmpty())
            .andExpect(jsonPath("$.secret").isNotEmpty())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID newCredentialId = UUID.fromString(extractJsonString(rotated, "credentialId"));
    String newSecret = extractJsonString(rotated, "secret");

    mockMvc
        .perform(
            get("/api/v1/kiosk/session")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, oldCredentialId.toString())
                .header(SECRET_HEADER, oldSecret)
                .header(TIMESTAMP_HEADER, Instant.now().toString())
                .header(NONCE_HEADER, UUID.randomUUID().toString()))
        .andExpect(status().isUnauthorized());

    mockMvc
        .perform(
            get("/api/v1/kiosk/session")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, newCredentialId.toString())
                .header(SECRET_HEADER, newSecret)
                .header(TIMESTAMP_HEADER, Instant.now().toString())
                .header(NONCE_HEADER, UUID.randomUUID().toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.kioskId").value(kioskId.toString()));
  }


  @Test
  void heartbeatRejectsUnauthenticatedInactiveAndMalformedSoftwareVersions() throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    String issued =
        mockMvc
            .perform(
                post("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID credentialId = UUID.fromString(extractJsonString(issued, "credentialId"));
    String secret = extractJsonString(issued, "secret");

    mockMvc
        .perform(
            post("/api/v1/kiosk/heartbeat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"softwareVersion\":\"1.2.3\"}"))
        .andExpect(status().isUnauthorized());

    mockMvc
        .perform(
            post("/api/v1/kiosk/heartbeat")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, credentialId.toString())
                .header(SECRET_HEADER, secret)
                .header(TIMESTAMP_HEADER, Instant.now().toString())
                .header(NONCE_HEADER, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"softwareVersion\":\"1.2.3\\\\nInjected\"}"))
        .andExpect(status().isBadRequest());

    Integer lastSeenCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk WHERE id = ? AND last_seen_at IS NOT NULL",
            Integer.class,
            kioskId);
    org.junit.jupiter.api.Assertions.assertEquals(0, lastSeenCount);

    jdbc.update(
        "UPDATE kiosk SET status = 'SUSPENDED', suspended_at = CURRENT_TIMESTAMP WHERE id = ?",
        kioskId);
    mockMvc
        .perform(
            post("/api/v1/kiosk/heartbeat")
                .header(DEVICE_HEADER, deviceId())
                .header(CREDENTIAL_HEADER, credentialId.toString())
                .header(SECRET_HEADER, secret)
                .header(TIMESTAMP_HEADER, Instant.now().toString())
                .header(NONCE_HEADER, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"softwareVersion\":\"1.2.4\"}"))
        .andExpect(status().isUnauthorized());

    lastSeenCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk WHERE id = ? AND last_seen_at IS NOT NULL",
            Integer.class,
            kioskId);
    org.junit.jupiter.api.Assertions.assertEquals(0, lastSeenCount);
  }

  private void insertAccount(UUID accountId, String username) {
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
    UUID roleId =
        jdbc.queryForObject("SELECT id FROM role WHERE code = ?", UUID.class, "SUPER_ADMIN");
    jdbc.update(
        "INSERT INTO user_role (user_id, role_id, assigned_by_user_id) VALUES (?, ?, NULL)",
        accountId,
        roleId);
  }

  private static String extractJsonString(String json, String field) {
    String marker = "\"" + field + "\":\"";
    int start = json.indexOf(marker);
    if (start < 0) {
      throw new IllegalArgumentException("Missing JSON field: " + field);
    }
    start += marker.length();
    int end = json.indexOf('"', start);
    if (end < 0) {
      throw new IllegalArgumentException("Malformed JSON field: " + field);
    }
    return json.substring(start, end);
  }

  private String deviceId() {
    return "AUTH-" + kioskId.toString().toUpperCase();
  }

  private static String sha256(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }
}
