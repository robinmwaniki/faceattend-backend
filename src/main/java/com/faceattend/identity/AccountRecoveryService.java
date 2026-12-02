package com.faceattend.identity;

import com.faceattend.identity.AccountRecoveryModels.RecoveryTokenResponse;
import com.faceattend.identity.AccountRecoveryModels.SessionRevocationResponse;
import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountRecoveryService {
  private static final int MAX_ISSUANCES_PER_ACCOUNT_PER_WINDOW = 3;

  private final JdbcTemplate jdbc;
  private final PasswordEncoder passwordEncoder;
  private final TokenSupport tokens;
  private final AuditEventService auditEventService;

  public AccountRecoveryService(
      JdbcTemplate jdbc,
      PasswordEncoder passwordEncoder,
      TokenSupport tokens,
      AuditEventService auditEventService) {
    this.jdbc = jdbc;
    this.passwordEncoder = passwordEncoder;
    this.tokens = tokens;
    this.auditEventService = auditEventService;
  }

  @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
  @Transactional
  public RecoveryTokenResponse issueRecoveryToken(UUID userId, Principal actor) {
    String status = lockAccount(userId);
    if (!"ACTIVE".equals(status) && !"LOCKED".equals(status)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Recovery is unavailable for this account status");
    }

    Integer recentIssuances =
        jdbc.queryForObject(
            """
            SELECT COUNT(*)
            FROM account_recovery_token
            WHERE user_id = ?
              AND created_at > CURRENT_TIMESTAMP - INTERVAL '1 hour'
            """,
            Integer.class,
            userId);
    if (recentIssuances != null && recentIssuances >= MAX_ISSUANCES_PER_ACCOUNT_PER_WINDOW) {
      throw new ResponseStatusException(
          HttpStatus.TOO_MANY_REQUESTS, "Recovery token issuance limit reached");
    }

    jdbc.update(
        """
        UPDATE account_recovery_token
        SET consumed_at = CURRENT_TIMESTAMP
        WHERE user_id = ? AND consumed_at IS NULL
        """,
        userId);
    String rawToken = tokens.newToken();
    Instant expiresAt =
        jdbc.queryForObject(
            """
            INSERT INTO account_recovery_token (user_id, token_hash, expires_at)
            VALUES (?, ?, CURRENT_TIMESTAMP + INTERVAL '15 minutes')
            RETURNING expires_at
            """,
            (rs, row) -> rs.getTimestamp("expires_at").toInstant(),
            userId,
            tokens.hash(rawToken));
    auditEventService.record(
        actor.userId(), "RECOVERY_TOKEN_ISSUED", "USER_ACCOUNT", userId, "SUCCESS");
    return new RecoveryTokenResponse(rawToken, expiresAt);
  }

  @Transactional
  public void resetPassword(String rawToken, String newPassword) {
    String tokenHash = tokens.hash(rawToken);
    List<UUID> userIds =
        jdbc.query(
            "SELECT user_id FROM account_recovery_token WHERE token_hash = ? AND consumed_at IS NULL",
            (rs, row) -> rs.getObject("user_id", UUID.class),
            tokenHash);
    if (userIds.isEmpty()) {
      throw invalidRecoveryToken();
    }

    UUID userId = userIds.getFirst();
    String accountStatus = lockAccount(userId);
    if (!"ACTIVE".equals(accountStatus) && !"LOCKED".equals(accountStatus)) {
      throw invalidRecoveryToken();
    }
    List<RecoveryToken> recoveryTokens =
        jdbc.query(
            """
            SELECT id, user_id
            FROM account_recovery_token
            WHERE token_hash = ? AND consumed_at IS NULL
            FOR UPDATE
            """,
            (rs, row) ->
                new RecoveryToken(
                    rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class)),
            tokenHash);
    if (recoveryTokens.isEmpty()) {
      throw invalidRecoveryToken();
    }
    RecoveryToken recoveryToken = recoveryTokens.getFirst();

    int consumed =
        jdbc.update(
            """
            UPDATE account_recovery_token
            SET consumed_at = CURRENT_TIMESTAMP
            WHERE id = ? AND consumed_at IS NULL AND expires_at > CURRENT_TIMESTAMP
            """,
            recoveryToken.id());
    if (consumed != 1) {
      throw invalidRecoveryToken();
    }

    jdbc.update(
        """
        UPDATE account_recovery_token
        SET consumed_at = CURRENT_TIMESTAMP
        WHERE user_id = ? AND consumed_at IS NULL
        """,
        recoveryToken.userId());
    jdbc.update(
        """
        UPDATE user_account
        SET password_hash = ?, password_changed_at = CURRENT_TIMESTAMP,
            failed_login_attempts = 0, locked_until = NULL, updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        passwordEncoder.encode(newPassword),
        recoveryToken.userId());
    jdbc.update(
        """
        UPDATE user_session
        SET revoked_at = CURRENT_TIMESTAMP
        WHERE user_id = ? AND revoked_at IS NULL
        """,
        recoveryToken.userId());
    auditEventService.record(
        null, "PASSWORD_RESET", "USER_ACCOUNT", recoveryToken.userId(), "SUCCESS");
  }

  @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
  @Transactional
  public SessionRevocationResponse revokeSessions(UUID userId, Principal actor) {
    lockAccount(userId);
    int revoked =
        jdbc.update(
            """
            UPDATE user_session
            SET revoked_at = CURRENT_TIMESTAMP
            WHERE user_id = ? AND revoked_at IS NULL
            """,
            userId);
    auditEventService.record(
        actor.userId(), "SESSIONS_REVOKED", "USER_ACCOUNT", userId, "SUCCESS");
    return new SessionRevocationResponse(revoked);
  }

  @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
  @Transactional
  public void unlockAccount(UUID userId, Principal actor) {
    String status = lockAccount(userId);
    if (!"LOCKED".equals(status)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Only administratively locked accounts can be unlocked");
    }
    jdbc.update(
        """
        UPDATE user_account
        SET status = 'ACTIVE', failed_login_attempts = 0, locked_until = NULL,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = ? AND status = 'LOCKED'
        """,
        userId);
    jdbc.update(
        """
        UPDATE user_session
        SET revoked_at = CURRENT_TIMESTAMP
        WHERE user_id = ? AND revoked_at IS NULL
        """,
        userId);
    auditEventService.record(actor.userId(), "ACCOUNT_UNLOCKED", "USER_ACCOUNT", userId, "SUCCESS");
  }

  private String lockAccount(UUID userId) {
    List<String> statuses =
        jdbc.query(
            "SELECT status FROM user_account WHERE id = ? FOR UPDATE",
            (rs, row) -> rs.getString("status"),
            userId);
    if (statuses.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
    }
    return statuses.getFirst();
  }

  private static ResponseStatusException invalidRecoveryToken() {
    return new ResponseStatusException(
        HttpStatus.UNAUTHORIZED, "Invalid or expired recovery token");
  }

  private record RecoveryToken(UUID id, UUID userId) {}
}
