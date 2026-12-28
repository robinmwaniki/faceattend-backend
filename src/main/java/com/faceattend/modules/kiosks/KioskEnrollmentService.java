package com.faceattend.modules.kiosks;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.kiosks.KioskModels.KioskCredentialResponse;
import com.faceattend.modules.kiosks.KioskModels.KioskEnrollmentAuthorizationResponse;
import com.faceattend.modules.kiosks.KioskModels.KioskEnrollmentRedemptionRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KioskEnrollmentService {
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Duration AUTHORIZATION_TTL = Duration.ofMinutes(5);
  private static final int MAX_FAILED_ATTEMPTS = 5;

  private final JdbcTemplate jdbc;
  private final AuditEventService auditEvents;

  public KioskEnrollmentService(JdbcTemplate jdbc, AuditEventService auditEvents) {
    this.jdbc = jdbc;
    this.auditEvents = auditEvents;
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public KioskEnrollmentAuthorizationResponse initiate(UUID kioskId, Principal actor) {
    String status =
        jdbc
            .query(
                "SELECT status FROM kiosk WHERE id = ? FOR UPDATE",
                (rs, row) -> rs.getString("status"),
                kioskId)
            .stream()
            .findFirst()
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Kiosk not found"));
    if (!"PENDING".equals(status)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Enrollment can only be initiated for a pending kiosk");
    }

    jdbc.update(
        """
        UPDATE kiosk_enrollment_authorization
        SET revoked_at = CURRENT_TIMESTAMP
        WHERE kiosk_id = ? AND redeemed_at IS NULL AND revoked_at IS NULL
        """,
        kioskId);

    byte[] authorizationBytes = new byte[32];
    RANDOM.nextBytes(authorizationBytes);
    String authorization =
        Base64.getUrlEncoder().withoutPadding().encodeToString(authorizationBytes);
    UUID authorizationId = UUID.randomUUID();
    Instant expiresAt = Instant.now().plus(AUTHORIZATION_TTL);
    jdbc.update(
        """
        INSERT INTO kiosk_enrollment_authorization (
            id, kiosk_id, authorization_hash, created_by_user_id, expires_at
        ) VALUES (?, ?, ?, ?, ?)
        """,
        authorizationId,
        kioskId,
        sha256(authorization),
        actor.userId(),
        java.sql.Timestamp.from(expiresAt));

    auditEvents.record(
        actor.userId(), "KIOSK_ENROLLMENT_AUTHORIZATION_ISSUED", "KIOSK", kioskId, "SUCCESS");
    return new KioskEnrollmentAuthorizationResponse(
        authorizationId, kioskId, authorization, expiresAt);
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public void revoke(UUID kioskId, UUID authorizationId, Principal actor) {
    int revoked =
        jdbc.update(
            """
            UPDATE kiosk_enrollment_authorization
            SET revoked_at = CURRENT_TIMESTAMP
            WHERE id = ? AND kiosk_id = ? AND redeemed_at IS NULL AND revoked_at IS NULL
            """,
            authorizationId,
            kioskId);
    if (revoked != 1) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Enrollment authorization is missing, expired, or already used");
    }
    auditEvents.record(
        actor.userId(), "KIOSK_ENROLLMENT_AUTHORIZATION_REVOKED", "KIOSK", kioskId, "SUCCESS");
  }

  @Transactional(noRollbackFor = ResponseStatusException.class)
  public KioskCredentialResponse redeem(UUID kioskId, KioskEnrollmentRedemptionRequest request) {
    List<EnrollmentRow> rows =
        jdbc.query(
            """
            SELECT a.id, a.authorization_hash, a.expires_at, a.redeemed_at, a.revoked_at,
                   a.failed_attempts, k.device_id, k.status
            FROM kiosk_enrollment_authorization a
            JOIN kiosk k ON k.id = a.kiosk_id
            WHERE a.kiosk_id = ?
            ORDER BY a.created_at DESC
            LIMIT 1
            FOR UPDATE OF a, k
            """,
            (rs, row) ->
                new EnrollmentRow(
                    rs.getObject("id", UUID.class),
                    rs.getString("authorization_hash"),
                    rs.getTimestamp("expires_at").toInstant(),
                    rs.getTimestamp("redeemed_at") == null
                        ? null
                        : rs.getTimestamp("redeemed_at").toInstant(),
                    rs.getTimestamp("revoked_at") == null
                        ? null
                        : rs.getTimestamp("revoked_at").toInstant(),
                    rs.getInt("failed_attempts"),
                    rs.getString("device_id"),
                    rs.getString("status")),
            kioskId);

    if (rows.size() != 1) {
      deny(kioskId, null, false);
    }
    EnrollmentRow enrollment = rows.getFirst();
    boolean tokenMatches =
        MessageDigest.isEqual(
            enrollment.authorizationHash().getBytes(StandardCharsets.US_ASCII),
            sha256(request.authorization()).getBytes(StandardCharsets.US_ASCII));
    boolean deviceMatches =
        enrollment.deviceId().trim().equalsIgnoreCase(request.deviceId().trim());
    boolean usable =
        enrollment.redeemedAt() == null
            && enrollment.revokedAt() == null
            && enrollment.expiresAt().isAfter(Instant.now())
            && "PENDING".equals(enrollment.kioskStatus());

    if (!tokenMatches) {
      // Unauthenticated guesses must not let an attacker revoke a valid enrollment.
      deny(kioskId, enrollment.id(), false);
    }
    if (!deviceMatches || !usable) {
      // Only a caller proving possession of the authorization can consume its retry budget.
      deny(kioskId, enrollment.id(), true);
    }

    byte[] secretBytes = new byte[32];
    RANDOM.nextBytes(secretBytes);
    String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
    UUID credentialId = UUID.randomUUID();

    jdbc.update(
        """
        UPDATE kiosk_credential
        SET active = FALSE, revoked_at = CURRENT_TIMESTAMP
        WHERE kiosk_id = ? AND active = TRUE
        """,
        kioskId);
    jdbc.update(
        """
        INSERT INTO kiosk_credential (id, kiosk_id, credential_id, secret_hash)
        VALUES (?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        kioskId,
        credentialId,
        sha256(secret));
    int redeemed =
        jdbc.update(
            """
            UPDATE kiosk_enrollment_authorization
            SET redeemed_at = CURRENT_TIMESTAMP
            WHERE id = ? AND redeemed_at IS NULL AND revoked_at IS NULL
              AND expires_at > CURRENT_TIMESTAMP
            """,
            enrollment.id());
    if (redeemed != 1) {
      throw new ResponseStatusException(
          HttpStatus.UNAUTHORIZED, "Enrollment authorization is invalid or expired");
    }

    auditEvents.record(null, "KIOSK_ENROLLMENT_REDEEMED", "KIOSK", kioskId, "SUCCESS");
    return new KioskCredentialResponse(credentialId, secret, Instant.now());
  }

  private void deny(UUID kioskId, UUID authorizationId, boolean countAttempt) {
    if (countAttempt && authorizationId != null) {
      jdbc.update(
          """
          UPDATE kiosk_enrollment_authorization
          SET failed_attempts = LEAST(failed_attempts + 1, ?),
              last_attempt_at = CURRENT_TIMESTAMP,
              revoked_at = CASE
                  WHEN failed_attempts + 1 >= ? THEN CURRENT_TIMESTAMP
                  ELSE revoked_at
              END
          WHERE id = ? AND redeemed_at IS NULL AND revoked_at IS NULL
          """,
          MAX_FAILED_ATTEMPTS,
          MAX_FAILED_ATTEMPTS,
          authorizationId);
    }
    auditEvents.record(null, "KIOSK_ENROLLMENT_REDEMPTION_DENIED", "KIOSK", kioskId, "DENIED");
    throw new ResponseStatusException(
        HttpStatus.UNAUTHORIZED, "Enrollment authorization is invalid or expired");
  }

  private static String sha256(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (java.security.NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }

  private record EnrollmentRow(
      UUID id,
      String authorizationHash,
      Instant expiresAt,
      Instant redeemedAt,
      Instant revokedAt,
      int failedAttempts,
      String deviceId,
      String kioskStatus) {}
}
