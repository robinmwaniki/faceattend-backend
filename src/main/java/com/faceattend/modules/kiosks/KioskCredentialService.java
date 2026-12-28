package com.faceattend.modules.kiosks;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.kiosks.KioskModels.KioskCredentialView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KioskCredentialService {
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


}
