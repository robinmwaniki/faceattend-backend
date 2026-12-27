package com.faceattend.modules.kiosks;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.kiosks.KioskModels.KioskCredentialResponse;
import com.faceattend.modules.kiosks.KioskModels.KioskCredentialView;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KioskCredentialService {
  private static final SecureRandom RANDOM = new SecureRandom();

  private final JdbcTemplate jdbc;
  private final AuditEventService auditEvents;

  public KioskCredentialService(JdbcTemplate jdbc, AuditEventService auditEvents) {
    this.jdbc = jdbc;
    this.auditEvents = auditEvents;
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional(readOnly = true)
  public List<KioskCredentialView> list(UUID kioskId) {
    Boolean exists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM kiosk WHERE id = ?)", Boolean.class, kioskId);
    if (!Boolean.TRUE.equals(exists)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Kiosk not found");
    }
    return jdbc.query(
        """
        SELECT credential_id, issued_at, revoked_at, active
        FROM kiosk_credential
        WHERE kiosk_id = ?
        ORDER BY issued_at DESC, credential_id
        """,
        (rs, row) ->
            new KioskCredentialView(
                rs.getObject("credential_id", UUID.class),
                rs.getTimestamp("issued_at").toInstant(),
                rs.getTimestamp("revoked_at") == null
                    ? null
                    : rs.getTimestamp("revoked_at").toInstant(),
                rs.getBoolean("active")),
        kioskId);
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public KioskCredentialResponse issue(UUID kioskId, Principal actor) {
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
    if (!"PENDING".equals(status) && !"ACTIVE".equals(status)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Credentials can only be issued to pending or active kiosks");
    }

    UUID credentialId = UUID.randomUUID();
    byte[] secretBytes = new byte[32];
    RANDOM.nextBytes(secretBytes);
    String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
    String secretHash = sha256(secret);
    jdbc.update(
        """
        INSERT INTO kiosk_credential (id, kiosk_id, credential_id, secret_hash)
        VALUES (?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        kioskId,
        credentialId,
        secretHash);
    auditEvents.record(actor.userId(), "KIOSK_CREDENTIAL_ISSUED", "KIOSK", kioskId, "SUCCESS");
    return new KioskCredentialResponse(credentialId, secret, Instant.now());
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public void revoke(UUID kioskId, UUID credentialId, Principal actor) {
    Boolean exists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM kiosk WHERE id = ?)", Boolean.class, kioskId);
    if (!Boolean.TRUE.equals(exists)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Kiosk not found");
    }
    int revoked =
        jdbc.update(
            """
            UPDATE kiosk_credential
            SET active = FALSE, revoked_at = CURRENT_TIMESTAMP
            WHERE kiosk_id = ? AND credential_id = ? AND active = TRUE
            """,
            kioskId,
            credentialId);
    if (revoked != 1) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Credential is missing or already revoked");
    }
    auditEvents.record(actor.userId(), "KIOSK_CREDENTIAL_REVOKED", "KIOSK", kioskId, "SUCCESS");
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public KioskCredentialResponse rotate(UUID kioskId, UUID credentialId, Principal actor) {
    String kioskStatus =
        jdbc
            .query(
                "SELECT status FROM kiosk WHERE id = ? FOR UPDATE",
                (rs, row) -> rs.getString("status"),
                kioskId)
            .stream()
            .findFirst()
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Kiosk not found"));
    if (!"PENDING".equals(kioskStatus) && !"ACTIVE".equals(kioskStatus)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Credentials can only be rotated for pending or active kiosks");
    }

    UUID oldCredentialId =
        jdbc
            .query(
                """
                SELECT credential_id
                FROM kiosk_credential
                WHERE kiosk_id = ? AND credential_id = ? AND active = TRUE
                FOR UPDATE
                """,
                (rs, row) -> rs.getObject("credential_id", UUID.class),
                kioskId,
                credentialId)
            .stream()
            .findFirst()
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        HttpStatus.CONFLICT, "Credential is missing or already revoked"));

    jdbc.update(
        """
        UPDATE kiosk_credential
        SET active = FALSE, revoked_at = CURRENT_TIMESTAMP
        WHERE kiosk_id = ? AND credential_id = ? AND active = TRUE
        """,
        kioskId,
        oldCredentialId);

    UUID newCredentialId = UUID.randomUUID();
    byte[] secretBytes = new byte[32];
    RANDOM.nextBytes(secretBytes);
    String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
    String secretHash = sha256(secret);
    jdbc.update(
        """
        INSERT INTO kiosk_credential (id, kiosk_id, credential_id, secret_hash)
        VALUES (?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        kioskId,
        newCredentialId,
        secretHash);
    auditEvents.record(actor.userId(), "KIOSK_CREDENTIAL_ROTATED", "KIOSK", kioskId, "SUCCESS");
    return new KioskCredentialResponse(newCredentialId, secret, Instant.now());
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
}
