package com.faceattend.modules.kiosks;

import static com.faceattend.modules.kiosks.KioskAuthenticationFilter.DEVICE_HEADER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.faceattend.identity.AuthService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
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
class KioskEnrollmentIntegrationTests {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_kiosk_enrollment_test")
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
  private UUID kioskId;
  private String adminUsername;
  private String hrUsername;
  private final String password = "Strong-test-password-123!";

  @BeforeEach
  void setUp() {
    adminId = UUID.randomUUID();
    hrId = UUID.randomUUID();
    kioskId = UUID.randomUUID();
    adminUsername = "enrollment-admin-" + UUID.randomUUID();
    hrUsername = "enrollment-hr-" + UUID.randomUUID();
    insertAccount(adminId, adminUsername, "SUPER_ADMIN");
    insertAccount(hrId, hrUsername, "HR_MANAGER");
    jdbc.update(
        """
        INSERT INTO kiosk (id, device_id, name, location, status)
        VALUES (?, ?, ?, ?, 'PENDING')
        """,
        kioskId,
        deviceId(),
        "Enrollment test kiosk",
        "Test lobby");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("DELETE FROM kiosk_request_nonce");
    jdbc.update("DELETE FROM kiosk_enrollment_authorization WHERE kiosk_id = ?", kioskId);
    jdbc.update("DELETE FROM kiosk_credential WHERE kiosk_id = ?", kioskId);
    jdbc.update("DELETE FROM kiosk WHERE id = ?", kioskId);
    jdbc.update("DELETE FROM user_session WHERE user_id IN (?, ?)", adminId, hrId);
    jdbc.update("DELETE FROM user_role WHERE user_id IN (?, ?)", adminId, hrId);
    jdbc.update("DELETE FROM user_account WHERE id IN (?, ?)", adminId, hrId);
  }

  @Test
  void pendingKioskCanRedeemAuthorizationOnceAndSecretIsNotInMetadata() throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    EnrollmentAuthorization authorization = initiate(adminToken);
    String rawAuthorization = authorization.authorization();
    UUID authorizationId = authorization.authorizationId();

    String storedHash =
        jdbc.queryForObject(
            "SELECT authorization_hash FROM kiosk_enrollment_authorization WHERE id = ?",
            String.class,
            authorizationId);
    assertEquals(sha256(rawAuthorization), storedHash);
    assertNotEquals(rawAuthorization, storedHash);

    MvcResult redeemed =
        redeem(rawAuthorization, deviceId()).andExpect(status().isOk()).andReturn();
    String credentialJson = redeemed.getResponse().getContentAsString();
    String secret = extractJsonString(credentialJson, "secret");
    UUID credentialId = UUID.fromString(extractJsonString(credentialJson, "credentialId"));
    assertTrue(secret.length() >= 40);
    assertEquals(
        sha256(secret),
        jdbc.queryForObject(
            "SELECT secret_hash FROM kiosk_credential WHERE credential_id = ?",
            String.class,
            credentialId));

    mockMvc
        .perform(
            get("/api/v1/admin/kiosks/" + kioskId + "/credentials")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].secret").doesNotExist())
        .andExpect(jsonPath("$[0].secretHash").doesNotExist());

    MvcResult replay =
        redeem(rawAuthorization, deviceId()).andExpect(status().isUnauthorized()).andReturn();
    assertTrue(!replay.getResponse().getContentAsString().contains(rawAuthorization));
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk_credential WHERE kiosk_id = ? AND active = TRUE",
            Integer.class,
            kioskId));
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk_enrollment_authorization WHERE id = ? AND redeemed_at IS NOT NULL",
            Integer.class,
            authorizationId));
  }

  @Test
  void invalidGuessesDoNotRevokeAuthorizationButProvenWrongDeviceAttemptsDo()
      throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    EnrollmentAuthorization authorization = initiate(adminToken);
    String rawAuthorization = authorization.authorization();

    for (int attempt = 0; attempt < 5; attempt++) {
      redeem("A".repeat(43), deviceId()).andExpect(status().isUnauthorized());
    }
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT failed_attempts FROM kiosk_enrollment_authorization WHERE kiosk_id = ?",
            Integer.class,
            kioskId));
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk_enrollment_authorization WHERE kiosk_id = ? AND revoked_at IS NOT NULL",
            Integer.class,
            kioskId));

    for (int attempt = 0; attempt < 5; attempt++) {
      redeem(rawAuthorization, "OTHER-DEVICE").andExpect(status().isUnauthorized());
    }
    assertEquals(
        5,
        jdbc.queryForObject(
            "SELECT failed_attempts FROM kiosk_enrollment_authorization WHERE kiosk_id = ?",
            Integer.class,
            kioskId));
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk_enrollment_authorization WHERE kiosk_id = ? AND revoked_at IS NOT NULL",
            Integer.class,
            kioskId));
    redeem(rawAuthorization, deviceId()).andExpect(status().isUnauthorized());
  }

  @Test
  void expiredAndExplicitlyRevokedAuthorizationsCannotBeRedeemed() throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    EnrollmentAuthorization expired = initiate(adminToken);
    String expiredToken = expired.authorization();
    UUID expiredId = expired.authorizationId();
    jdbc.update(
        "UPDATE kiosk_enrollment_authorization SET expires_at = CURRENT_TIMESTAMP WHERE id = ?",
        expiredId);
    redeem(expiredToken, deviceId()).andExpect(status().isUnauthorized());

    EnrollmentAuthorization next = initiate(adminToken);
    String nextToken = next.authorization();
    UUID nextId = next.authorizationId();
    mockMvc
        .perform(
            post(
                    "/api/v1/admin/kiosks/"
                        + kioskId
                        + "/enrollment-authorizations/"
                        + nextId
                        + "/revoke")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isNoContent());
    redeem(nextToken, deviceId()).andExpect(status().isUnauthorized());
  }

  @Test
  void onlySuperAdminCanInitiateAndOnlyPendingKiosksCanBeEnrolled() throws Exception {
    String hrToken = authService.login(hrUsername, password).accessToken();
    mockMvc
        .perform(
            post("/api/v1/admin/kiosks/" + kioskId + "/enrollment-authorizations")
                .header("Authorization", "Bearer " + hrToken))
        .andExpect(status().isForbidden());

    String adminToken = authService.login(adminUsername, password).accessToken();
    jdbc.update(
        "UPDATE kiosk SET status = 'ACTIVE', activated_at = CURRENT_TIMESTAMP WHERE id = ?",
        kioskId);
    mockMvc
        .perform(
            post("/api/v1/admin/kiosks/" + kioskId + "/enrollment-authorizations")
                .header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isConflict());
  }

  @Test
  void concurrentRedemptionCreatesExactlyOneCredential() throws Exception {
    String adminToken = authService.login(adminUsername, password).accessToken();
    String rawAuthorization = initiate(adminToken).authorization();
    CountDownLatch start = new CountDownLatch(1);
    try (var executor = Executors.newFixedThreadPool(2)) {
      var first = executor.submit(() -> redeemConcurrently(start, rawAuthorization));
      var second = executor.submit(() -> redeemConcurrently(start, rawAuthorization));
      start.countDown();
      int firstStatus = first.get();
      int secondStatus = second.get();
      assertTrue(
          (firstStatus == 200 && secondStatus == 401)
              || (firstStatus == 401 && secondStatus == 200));
    }
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk_credential WHERE kiosk_id = ?",
            Integer.class,
            kioskId));
  }

  private EnrollmentAuthorization initiate(String adminToken) throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post("/api/v1/admin/kiosks/" + kioskId + "/enrollment-authorizations")
                    .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.authorizationId").isNotEmpty())
            .andExpect(jsonPath("$.authorization").isNotEmpty())
            .andExpect(jsonPath("$.secret").doesNotExist())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    return new EnrollmentAuthorization(
        UUID.fromString(extractJsonString(body, "authorizationId")),
        extractJsonString(body, "authorization"));
  }

  private org.springframework.test.web.servlet.ResultActions redeem(
      String authorization, String suppliedDeviceId) throws Exception {
    return mockMvc
        .perform(
            post("/api/v1/kiosk/enrollment/" + kioskId + "/redeem")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"deviceId\":\"" + suppliedDeviceId
                        + "\",\"authorization\":\"" + authorization + "\"}"));
  }

  private int redeemConcurrently(CountDownLatch start, String authorization) throws Exception {
    start.await();
    return redeem(authorization, deviceId()).andReturn().getResponse().getStatus();
  }

  private void insertAccount(UUID accountId, String username, String roleCode) {
    jdbc.update(
        """
        INSERT INTO user_account (
          id, username, username_normalized, password_hash, status, failed_login_attempts
        ) VALUES (?, ?, ?, ?, 'ACTIVE', 0)
        """,
        accountId,
        username,
        username,
        passwordEncoder.encode(password));
    UUID roleId =
        jdbc.queryForObject("SELECT id FROM role WHERE code = ?", UUID.class, roleCode);
    jdbc.update(
        "INSERT INTO user_role (user_id, role_id, assigned_by_user_id) VALUES (?, ?, NULL)",
        accountId,
        roleId);
  }

  private String deviceId() {
    return "ENROLL-" + kioskId.toString().toUpperCase();
  }

  private static String sha256(String value) throws Exception {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
  }

  private static String extractJsonString(String json, String field) {
    String marker = "\"" + field + "\":\"";
    int start = json.indexOf(marker);
    if (start < 0) throw new IllegalArgumentException("Missing JSON field: " + field);
    start += marker.length();
    int end = json.indexOf('"', start);
    if (end < 0) throw new IllegalArgumentException("Malformed JSON field: " + field);
    return json.substring(start, end);
  }

  private record EnrollmentAuthorization(UUID authorizationId, String authorization) {}

}
