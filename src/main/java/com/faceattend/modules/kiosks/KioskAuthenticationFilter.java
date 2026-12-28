package com.faceattend.modules.kiosks;

import com.faceattend.modules.kiosks.KioskModels.KioskPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class KioskAuthenticationFilter extends OncePerRequestFilter {
  public static final String DEVICE_HEADER = "X-Kiosk-Device-ID";
  public static final String CREDENTIAL_HEADER = "X-Kiosk-Credential-ID";
  public static final String SECRET_HEADER = "X-Kiosk-Secret";
  public static final String TIMESTAMP_HEADER = "X-Kiosk-Timestamp";
  public static final String NONCE_HEADER = "X-Kiosk-Nonce";

  private static final Duration REQUEST_WINDOW = Duration.ofMinutes(5);

  private final JdbcTemplate jdbc;
  private final RequestAttributeSecurityContextRepository securityContextRepository =
      new RequestAttributeSecurityContextRepository();

  public KioskAuthenticationFilter(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !request.getRequestURI().startsWith("/api/v1/kiosk/")\n        || "/api/v1/kiosk/enrollment/redeem".equals(request.getRequestURI());
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    String deviceId = request.getHeader(DEVICE_HEADER);
    String credentialId = request.getHeader(CREDENTIAL_HEADER);
    String secret = request.getHeader(SECRET_HEADER);
    String timestamp = request.getHeader(TIMESTAMP_HEADER);
    String nonce = request.getHeader(NONCE_HEADER);

    if (deviceId == null
        || credentialId == null
        || secret == null
        || timestamp == null
        || nonce == null) {
      response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid kiosk authentication");
      return;
    }

    UUID credentialUuid;
    UUID nonceUuid;
    Instant requestTime;
    try {
      credentialUuid = UUID.fromString(credentialId);
      nonceUuid = UUID.fromString(nonce);
      requestTime = Instant.parse(timestamp);
    } catch (RuntimeException exception) {
      response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid kiosk authentication");
      return;
    }

    Instant now = Instant.now();
    if (requestTime.isBefore(now.minus(REQUEST_WINDOW))
        || requestTime.isAfter(now.plus(REQUEST_WINDOW))) {
      response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid kiosk authentication");
      return;
    }

    List<KioskCredentialRow> matches =
        jdbc.query(
            """
            SELECT k.id, k.device_id, c.secret_hash
            FROM kiosk k
            JOIN kiosk_credential c ON c.kiosk_id = k.id
            WHERE upper(trim(k.device_id)) = ?
              AND c.credential_id = ?
              AND c.active = TRUE
              AND k.status = 'ACTIVE'
              AND c.revoked_at IS NULL
            """,
            (rs, row) ->
                new KioskCredentialRow(
                    rs.getObject("id", UUID.class),
                    rs.getString("device_id"),
                    rs.getString("secret_hash")),
            deviceId.trim().toUpperCase(),
            credentialUuid);
    if (matches.size() != 1) {
      response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid kiosk authentication");
      return;
    }

    KioskCredentialRow match = matches.getFirst();
    String candidateHash = sha256(secret);
    if (!MessageDigest.isEqual(
        match.secretHash().getBytes(StandardCharsets.US_ASCII),
        candidateHash.getBytes(StandardCharsets.US_ASCII))) {
      response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid kiosk authentication");
      return;
    }

    jdbc.update(
        "DELETE FROM kiosk_request_nonce WHERE seen_at < ?",
        Timestamp.from(now.minus(REQUEST_WINDOW)));
    int inserted =
        jdbc.update(
            """
            INSERT INTO kiosk_request_nonce (kiosk_id, nonce)
            VALUES (?, ?)
            ON CONFLICT (kiosk_id, nonce) DO NOTHING
            """,
            match.kioskId(),
            nonceUuid);
    if (inserted != 1) {
      response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Replay detected");
      return;
    }

    KioskPrincipal principal = new KioskPrincipal(match.kioskId(), match.deviceId());
    UsernamePasswordAuthenticationToken authentication =
        UsernamePasswordAuthenticationToken.authenticated(
            principal, null, List.of(new SimpleGrantedAuthority("ROLE_KIOSK")));
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(authentication);
    SecurityContextHolder.setContext(context);
    securityContextRepository.saveContext(context, request, response);
    try {
      filterChain.doFilter(request, response);
    } finally {
      SecurityContextHolder.clearContext();
    }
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

  private record KioskCredentialRow(UUID kioskId, String deviceId, String secretHash) {}
}
