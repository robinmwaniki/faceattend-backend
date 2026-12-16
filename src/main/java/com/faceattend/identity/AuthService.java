package com.faceattend.identity;

import com.faceattend.identity.AuthModels.AuthResponse;
import com.faceattend.identity.AuthModels.CurrentUser;
import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {
  private static final int MAX_FAILED_ATTEMPTS = 5;
  private static final Duration LOCKOUT_TTL = Duration.ofMinutes(15);
  private static final Duration SESSION_TTL = Duration.ofMinutes(15);
  private static final String DUMMY_PASSWORD_HASH =
      "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";
  private final JdbcTemplate jdbc;
  private final PasswordEncoder passwordEncoder;
  private final TokenSupport tokens;
  private final AuditEventService auditEvents;

  public AuthService(
      JdbcTemplate jdbc,
      PasswordEncoder passwordEncoder,
      TokenSupport tokens,
      AuditEventService auditEvents) {
    this.jdbc = jdbc;
    this.passwordEncoder = passwordEncoder;
    this.tokens = tokens;
    this.auditEvents = auditEvents;
  }

  @Transactional(noRollbackFor = ResponseStatusException.class)
  public AuthResponse login(String username, String password) {
    String normalized = username.trim().toLowerCase(java.util.Locale.ROOT);
    List<Account> accounts =
        jdbc.query(
            "SELECT id, username, password_hash, status, failed_login_attempts, locked_until "
                + "FROM user_account WHERE username_normalized = ? FOR UPDATE",
            (rs, row) -> mapAccount(rs),
            normalized);
    if (accounts.isEmpty()) {
      passwordEncoder.matches(password, DUMMY_PASSWORD_HASH);
      auditEvents.record(null, "AUTH_LOGIN_FAILED", "USER_ACCOUNT", null, "DENIED");
      throw unauthorized();
    }

    Account account = accounts.getFirst();
    Instant now = Instant.now();
    if (!"ACTIVE".equals(account.status())) {
      auditEvents.record(account.id(), "AUTH_LOGIN_FAILED", "USER_ACCOUNT", account.id(), "DENIED");
      throw unauthorized();
    }
    int failedAttempts = account.failedAttempts();
    if (account.lockedUntil() != null) {
      if (account.lockedUntil().isAfter(now)) {
        auditEvents.record(
            account.id(), "AUTH_LOGIN_LOCKED", "USER_ACCOUNT", account.id(), "DENIED");
        throw unauthorized();
      }
      jdbc.update(
          "UPDATE user_account SET failed_login_attempts = 0, locked_until = NULL, "
              + "updated_at = CURRENT_TIMESTAMP WHERE id = ?",
          account.id());
      failedAttempts = 0;
    }

    if (!passwordEncoder.matches(password, account.passwordHash())) {
      int attempts = failedAttempts + 1;
      if (attempts >= MAX_FAILED_ATTEMPTS) {
        jdbc.update(
            "UPDATE user_account SET failed_login_attempts = ?, locked_until = ?, "
                + "updated_at = CURRENT_TIMESTAMP WHERE id = ?",
            attempts,
            Timestamp.from(now.plus(LOCKOUT_TTL)),
            account.id());
      } else {
        jdbc.update(
            "UPDATE user_account SET failed_login_attempts = ?, "
                + "updated_at = CURRENT_TIMESTAMP WHERE id = ?",
            attempts,
            account.id());
      }
      auditEvents.record(account.id(), "AUTH_LOGIN_FAILED", "USER_ACCOUNT", account.id(), "DENIED");
      throw unauthorized();
    }

    jdbc.update(
        "UPDATE user_account SET failed_login_attempts = 0, locked_until = NULL, "
            + "last_login_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
        account.id());
    AuthResponse response = issue(account.id(), account.username());
    auditEvents.record(
        account.id(), "AUTH_LOGIN_SUCCEEDED", "USER_ACCOUNT", account.id(), "SUCCESS");
    return response;
  }

  @Transactional(noRollbackFor = ResponseStatusException.class)
  public AuthResponse refresh(String rawToken) {
    String hash = tokens.hash(rawToken);
    List<Session> sessions =
        jdbc.query(
            "SELECT s.id, s.user_id, s.expires_at, u.username, u.status FROM user_session s "
                + "JOIN user_account u ON u.id = s.user_id "
                + "WHERE s.token_hash = ? AND s.revoked_at IS NULL FOR UPDATE",
            (rs, row) ->
                new Session(
                    rs.getObject("id", UUID.class),
                    rs.getObject("user_id", UUID.class),
                    rs.getTimestamp("expires_at").toInstant(),
                    rs.getString("username"),
                    rs.getString("status")),
            hash);
    if (sessions.isEmpty()) {
      auditEvents.record(null, "AUTH_REFRESH_FAILED", "USER_SESSION", null, "DENIED");
      throw unauthorized();
    }

    Session session = sessions.getFirst();
    Instant now = Instant.now();
    if (!session.expiresAt().isAfter(now) || !"ACTIVE".equals(session.status())) {
      auditEvents.record(
          session.userId(), "AUTH_REFRESH_FAILED", "USER_SESSION", session.id(), "DENIED");
      throw unauthorized();
    }

    int revoked =
        jdbc.update(
            "UPDATE user_session SET revoked_at = CURRENT_TIMESTAMP "
                + "WHERE id = ? AND revoked_at IS NULL",
            session.id());
    if (revoked != 1) {
      auditEvents.record(
          session.userId(), "AUTH_REFRESH_FAILED", "USER_SESSION", session.id(), "DENIED");
      throw unauthorized();
    }
    AuthResponse response = issue(session.userId(), session.username());
    auditEvents.record(
        session.userId(), "AUTH_SESSION_REFRESHED", "USER_SESSION", session.id(), "SUCCESS");
    return response;
  }

  @Transactional
  public void logout(String rawToken) {
    String tokenHash = tokens.hash(rawToken);
    List<UUID> userIds =
        jdbc.query(
            "SELECT user_id FROM user_session WHERE token_hash = ? AND revoked_at IS NULL FOR UPDATE",
            (rs, row) -> rs.getObject("user_id", UUID.class),
            tokenHash);
    int revoked =
        jdbc.update(
            "UPDATE user_session SET revoked_at = CURRENT_TIMESTAMP "
                + "WHERE token_hash = ? AND revoked_at IS NULL",
            tokenHash);
    if (revoked == 1 && !userIds.isEmpty()) {
      auditEvents.record(userIds.getFirst(), "AUTH_LOGOUT", "USER_SESSION", null, "SUCCESS");
    }
  }

  public CurrentUser currentUser(Principal principal) {
    return new CurrentUser(principal.userId(), principal.username(), principal.roles());
  }

  private AuthResponse issue(UUID userId, String username) {
    String rawToken = tokens.newToken();
    Instant expires = Instant.now().plus(SESSION_TTL);
    jdbc.update(
        "INSERT INTO user_session (user_id, token_hash, expires_at) VALUES (?, ?, ?)",
        userId,
        tokens.hash(rawToken),
        Timestamp.from(expires));
    List<String> roles =
        jdbc.query(
            "SELECT r.code FROM role r JOIN user_role ur ON ur.role_id = r.id "
                + "WHERE ur.user_id = ? ORDER BY r.code",
            (rs, row) -> rs.getString("code"),
            userId);
    return new AuthResponse(rawToken, "Bearer", expires, userId, username, roles);
  }

  private static Account mapAccount(ResultSet rs) throws SQLException {
    var locked = rs.getTimestamp("locked_until");
    return new Account(
        rs.getObject("id", UUID.class),
        rs.getString("username"),
        rs.getString("password_hash"),
        rs.getString("status"),
        rs.getInt("failed_login_attempts"),
        locked == null ? null : locked.toInstant());
  }

  private static ResponseStatusException unauthorized() {
    return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials or session");
  }

  private record Account(
      UUID id,
      String username,
      String passwordHash,
      String status,
      int failedAttempts,
      Instant lockedUntil) {}

  private record Session(UUID id, UUID userId, Instant expiresAt, String username, String status) {}
}
