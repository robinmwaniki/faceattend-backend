package com.faceattend.modules.kiosks;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.kiosks.KioskModels.KioskPage;
import com.faceattend.modules.kiosks.KioskModels.KioskStatus;
import com.faceattend.modules.kiosks.KioskModels.KioskView;
import com.faceattend.modules.kiosks.KioskModels.KioskWriteRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KioskService {
  private static final int MAX_PAGE_SIZE = 100;
  private static final String SELECT =
      """
      SELECT id, device_id, name, location, status, registered_at, activated_at,
             suspended_at, revoked_at, last_seen_at, software_version,
             created_at, updated_at
      FROM kiosk
      """;

  private final JdbcTemplate jdbc;
  private final AuditEventService auditEvents;

  public KioskService(JdbcTemplate jdbc, AuditEventService auditEvents) {
    this.jdbc = jdbc;
    this.auditEvents = auditEvents;
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public KioskView register(KioskWriteRequest request, Principal actor) {
    String deviceId = normalizeRequired(request.deviceId(), "Device identifier");
    String name = normalizeRequired(request.name(), "Kiosk name");
    String location = normalizeRequired(request.location(), "Location");
    UUID kioskId = UUID.randomUUID();
    try {
      jdbc.update(
          """
          INSERT INTO kiosk (id, device_id, name, location, status)
          VALUES (?, ?, ?, ?, 'PENDING')
          """,
          kioskId,
          deviceId,
          name,
          location);
    } catch (DuplicateKeyException exception) {
      throw duplicateConflict();
    }
    auditEvents.record(actor.userId(), "KIOSK_REGISTERED", "KIOSK", kioskId, "SUCCESS");
    return findById(kioskId);
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional(readOnly = true)
  public KioskPage list(int page, int size, KioskStatus status) {
    if (page < 0 || page > 100000 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    }
    StringBuilder where = new StringBuilder(" WHERE 1 = 1");
    List<Object> parameters = new ArrayList<>();
    if (status != null) {
      where.append(" AND status = ?");
      parameters.add(status.name());
    }
    Integer total =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk" + where, Integer.class, parameters.toArray());
    List<Object> pageParameters = new ArrayList<>(parameters);
    pageParameters.add(size);
    pageParameters.add((long) page * size);
    List<KioskView> kiosks =
        jdbc.query(
            SELECT + where + " ORDER BY upper(trim(device_id)), id LIMIT ? OFFSET ?",
            (rs, row) -> map(rs),
            pageParameters.toArray());
    long totalElements = total == null ? 0 : total;
    int totalPages = (int) Math.ceil((double) totalElements / size);
    return new KioskPage(kiosks, totalElements, page, size, totalPages);
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional(readOnly = true)
  public KioskView get(UUID kioskId) {
    return findById(kioskId);
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public KioskView update(UUID kioskId, KioskWriteRequest request, Principal actor) {
    KioskView current = lockAndGet(kioskId);
    if (current.status() == KioskStatus.REVOKED) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Revoked kiosks cannot be updated");
    }
    String deviceId = normalizeRequired(request.deviceId(), "Device identifier");
    String name = normalizeRequired(request.name(), "Kiosk name");
    String location = normalizeRequired(request.location(), "Location");
    try {
      jdbc.update(
          """
          UPDATE kiosk
          SET device_id = ?, name = ?, location = ?, updated_at = CURRENT_TIMESTAMP
          WHERE id = ?
          """,
          deviceId,
          name,
          location,
          kioskId);
    } catch (DuplicateKeyException exception) {
      throw duplicateConflict();
    }
    auditEvents.record(actor.userId(), "KIOSK_UPDATED", "KIOSK", kioskId, "SUCCESS");
    return findById(kioskId);
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public KioskView activate(UUID kioskId, Principal actor) {
    KioskView kiosk = lockAndGet(kioskId);
    if (kiosk.status() != KioskStatus.PENDING) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Only pending kiosks can be activated");
    }
    Integer activeCredentials =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM kiosk_credential WHERE kiosk_id = ? AND active = TRUE",
            Integer.class,
            kioskId);
    if (activeCredentials == null || activeCredentials == 0) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Kiosk must complete secure enrollment before activation");
    }
    jdbc.update(
        """
        UPDATE kiosk
        SET status = 'ACTIVE', activated_at = CURRENT_TIMESTAMP,
            suspended_at = NULL, revoked_at = NULL, updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        kioskId);
    auditEvents.record(actor.userId(), "KIOSK_ACTIVATED", "KIOSK", kioskId, "SUCCESS");
    return findById(kioskId);
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public KioskView suspend(UUID kioskId, Principal actor) {
    KioskView kiosk = lockAndGet(kioskId);
    if (kiosk.status() != KioskStatus.ACTIVE) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Only active kiosks can be suspended");
    }
    jdbc.update(
        """
        UPDATE kiosk
        SET status = 'SUSPENDED', suspended_at = CURRENT_TIMESTAMP,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        kioskId);
    auditEvents.record(actor.userId(), "KIOSK_SUSPENDED", "KIOSK", kioskId, "SUCCESS");
    return findById(kioskId);
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public KioskView reactivate(UUID kioskId, Principal actor) {
    KioskView kiosk = lockAndGet(kioskId);
    if (kiosk.status() != KioskStatus.SUSPENDED) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Only suspended kiosks can be reactivated");
    }
    jdbc.update(
        """
        UPDATE kiosk
        SET status = 'ACTIVE', suspended_at = NULL, updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        kioskId);
    auditEvents.record(actor.userId(), "KIOSK_REACTIVATED", "KIOSK", kioskId, "SUCCESS");
    return findById(kioskId);
  }

  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @Transactional
  public KioskView revoke(UUID kioskId, Principal actor) {
    KioskView kiosk = lockAndGet(kioskId);
    if (kiosk.status() == KioskStatus.REVOKED) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Kiosk is already revoked");
    }
    jdbc.update(
        """
        UPDATE kiosk
        SET status = 'REVOKED', revoked_at = CURRENT_TIMESTAMP,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        kioskId);
    jdbc.update(
        """
        UPDATE kiosk_credential
        SET active = FALSE, revoked_at = CURRENT_TIMESTAMP
        WHERE kiosk_id = ? AND active = TRUE
        """,
        kioskId);
    auditEvents.record(actor.userId(), "KIOSK_REVOKED", "KIOSK", kioskId, "SUCCESS");
    return findById(kioskId);
  }

  private KioskView lockAndGet(UUID kioskId) {
    return jdbc.query(SELECT + " WHERE id = ? FOR UPDATE", (rs, row) -> map(rs), kioskId).stream()
        .findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Kiosk not found"));
  }

  private KioskView findById(UUID kioskId) {
    return jdbc.query(SELECT + " WHERE id = ?", (rs, row) -> map(rs), kioskId).stream()
        .findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Kiosk not found"));
  }

  private static KioskView map(ResultSet rs) throws SQLException {
    java.sql.Timestamp lastSeen = rs.getTimestamp("last_seen_at");
    Instant lastSeenInstant = lastSeen == null ? null : lastSeen.toInstant();
    boolean stale =
        lastSeenInstant == null
            || lastSeenInstant.isBefore(Instant.now().minus(Duration.ofMinutes(5)));
    return new KioskView(
        rs.getObject("id", UUID.class),
        rs.getString("device_id"),
        rs.getString("name"),
        rs.getString("location"),
        KioskStatus.valueOf(rs.getString("status")),
        stale,
        lastSeenInstant,
        rs.getString("software_version"),
        rs.getTimestamp("registered_at").toInstant(),
        rs.getTimestamp("activated_at") == null
            ? null
            : rs.getTimestamp("activated_at").toInstant(),
        rs.getTimestamp("suspended_at") == null
            ? null
            : rs.getTimestamp("suspended_at").toInstant(),
        rs.getTimestamp("revoked_at") == null ? null : rs.getTimestamp("revoked_at").toInstant(),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant());
  }

  private static String normalizeRequired(String value, String fieldName) {
    if (value == null || value.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, fieldName + " cannot be blank");
    }
    String normalized =
        "Device identifier".equals(fieldName)
            ? value.trim().toUpperCase(Locale.ROOT)
            : value.trim();
    int maxLength = "Device identifier".equals(fieldName) ? 100 : 150;
    if (normalized.length() > maxLength) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, fieldName + " exceeds " + maxLength + " characters");
    }
    return normalized;
  }

  private static ResponseStatusException duplicateConflict() {
    return new ResponseStatusException(
        HttpStatus.CONFLICT, "A kiosk with this device identifier already exists");
  }
}
