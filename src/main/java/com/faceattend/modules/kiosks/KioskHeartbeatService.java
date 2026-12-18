package com.faceattend.modules.kiosks;

import com.faceattend.modules.kiosks.KioskModels.HeartbeatRequest;
import com.faceattend.modules.kiosks.KioskModels.HeartbeatResponse;
import com.faceattend.modules.kiosks.KioskModels.KioskPrincipal;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KioskHeartbeatService {
  private final JdbcTemplate jdbc;

  public KioskHeartbeatService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional
  public HeartbeatResponse record(KioskPrincipal principal, HeartbeatRequest request) {
    Instant now = Instant.now();
    String softwareVersion =
        request == null || request.softwareVersion() == null
            ? null
            : request.softwareVersion().trim();
    if (softwareVersion != null && softwareVersion.isBlank()) {
      softwareVersion = null;
    }
    int updated =
        jdbc.update(
            """
            UPDATE kiosk
            SET last_seen_at = ?, software_version = COALESCE(?, software_version),
                updated_at = ?
            WHERE id = ? AND status = 'ACTIVE'
            """,
            Timestamp.from(now),
            softwareVersion,
            Timestamp.from(now),
            principal.kioskId());
    if (updated != 1) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Kiosk is not active");
    }
    String persistedVersion =
        jdbc.queryForObject(
            "SELECT software_version FROM kiosk WHERE id = ?", String.class, principal.kioskId());
    return new HeartbeatResponse(principal.kioskId(), now, persistedVersion);
  }
}
