package com.faceattend.authorization;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RoleAdministrationService {
  private static final Set<String> SYSTEM_ROLES =
      Set.of("SUPER_ADMIN", "HR_MANAGER", "DEPARTMENT_MANAGER", "EMPLOYEE");
  private static final long SUPER_ADMIN_CHANGE_LOCK = 714_2026L;

  private final JdbcTemplate jdbc;
  private final AuditEventService auditEventService;

  public RoleAdministrationService(JdbcTemplate jdbc, AuditEventService auditEventService) {
    this.jdbc = jdbc;
    this.auditEventService = auditEventService;
  }

  @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
  @Transactional
  public void assignRole(UUID targetUserId, String requestedRoleCode, Principal actor) {
    String roleCode = normalizeRoleCode(requestedRoleCode);
    UUID roleId = findRoleId(roleCode);
    ensureAccountExists(targetUserId);

    int inserted =
        jdbc.update(
            """
            INSERT INTO user_role (user_id, role_id, assigned_by_user_id)
            VALUES (?, ?, ?)
            ON CONFLICT (user_id, role_id) DO NOTHING
            """,
            targetUserId,
            roleId,
            actor.userId());
    if (inserted == 1) {
      writeAudit(actor.userId(), targetUserId, "ROLE_GRANTED", roleCode);
    }
  }

  @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
  @Transactional
  public void revokeRole(UUID targetUserId, String requestedRoleCode, Principal actor) {
    String roleCode = normalizeRoleCode(requestedRoleCode);
    UUID roleId = findRoleId(roleCode);
    ensureAccountExists(targetUserId);

    if ("SUPER_ADMIN".equals(roleCode)) {
      jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> {}, SUPER_ADMIN_CHANGE_LOCK);
      Integer activeAdmins =
          jdbc.queryForObject(
              """
              SELECT COUNT(*)
              FROM user_role ur
              JOIN role r ON r.id = ur.role_id
              JOIN user_account ua ON ua.id = ur.user_id
              WHERE r.code = 'SUPER_ADMIN' AND ua.status = 'ACTIVE'
              """,
              Integer.class);
      Boolean targetHasRole =
          jdbc.queryForObject(
              "SELECT EXISTS (SELECT 1 FROM user_role WHERE user_id = ? AND role_id = ?)",
              Boolean.class,
              targetUserId,
              roleId);
      String targetStatus =
          jdbc.queryForObject(
              "SELECT status FROM user_account WHERE id = ? FOR UPDATE",
              String.class,
              targetUserId);
      if (Boolean.TRUE.equals(targetHasRole)
          && "ACTIVE".equals(targetStatus)
          && activeAdmins != null
          && activeAdmins <= 1) {
        throw new ResponseStatusException(
            HttpStatus.CONFLICT, "The last active Super Admin role cannot be revoked");
      }
    }

    int deleted =
        jdbc.update(
            "DELETE FROM user_role WHERE user_id = ? AND role_id = ?", targetUserId, roleId);
    if (deleted == 1) {
      writeAudit(actor.userId(), targetUserId, "ROLE_REVOKED", roleCode);
    }
  }

  private String normalizeRoleCode(String requestedRoleCode) {
    String roleCode =
        requestedRoleCode == null ? "" : requestedRoleCode.trim().toUpperCase(Locale.ROOT);
    if (!SYSTEM_ROLES.contains(roleCode)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown system role");
    }
    return roleCode;
  }

  private UUID findRoleId(String roleCode) {
    return jdbc
        .query(
            "SELECT id FROM role WHERE code = ?",
            (rs, row) -> rs.getObject("id", UUID.class),
            roleCode)
        .stream()
        .findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Role not found"));
  }

  private void ensureAccountExists(UUID userId) {
    Boolean exists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM user_account WHERE id = ?)", Boolean.class, userId);
    if (!Boolean.TRUE.equals(exists)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
    }
  }

  private void writeAudit(UUID actorId, UUID targetId, String action, String roleCode) {
    jdbc.update(
        """
        INSERT INTO access_control_audit (actor_user_id, target_user_id, action, role_code)
        VALUES (?, ?, ?, ?)
        """,
        actorId,
        targetId,
        action,
        roleCode);
    auditEventService.record(actorId, action, "USER_ACCOUNT", targetId, "SUCCESS");
  }
}
