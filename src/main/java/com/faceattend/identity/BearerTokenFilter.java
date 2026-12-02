package com.faceattend.identity;

import com.faceattend.identity.AuthModels.Principal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class BearerTokenFilter extends OncePerRequestFilter {
  private final JdbcTemplate jdbc;
  private final TokenSupport tokens;

  public BearerTokenFilter(JdbcTemplate jdbc, TokenSupport tokens) {
    this.jdbc = jdbc;
    this.tokens = tokens;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    String header = request.getHeader("Authorization");
    if (header != null && header.startsWith("Bearer ")) {
      String raw = header.substring(7).trim();
      if (!raw.isEmpty()) {
        List<Principal> principals =
            jdbc.query(
                "SELECT u.id, u.username FROM user_session s "
                    + "JOIN user_account u ON u.id = s.user_id "
                    + "WHERE s.token_hash = ? AND s.revoked_at IS NULL "
                    + "AND s.expires_at > CURRENT_TIMESTAMP AND u.status = 'ACTIVE'",
                (rs, row) ->
                    new Principal(
                        rs.getObject("id", UUID.class), rs.getString("username"), List.of()),
                tokens.hash(raw));
        if (!principals.isEmpty()) {
          Principal base = principals.getFirst();
          List<String> roles =
              jdbc.query(
                  "SELECT r.code FROM role r JOIN user_role ur ON ur.role_id = r.id "
                      + "WHERE ur.user_id = ?",
                  (rs, row) -> rs.getString("code"),
                  base.userId());
          Principal principal = new Principal(base.userId(), base.username(), roles);
          var authentication =
              new UsernamePasswordAuthenticationToken(
                  principal,
                  null,
                  roles.stream()
                      .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                      .toList());
          SecurityContextHolder.getContext().setAuthentication(authentication);
        }
      }
    }
    filterChain.doFilter(request, response);
  }
}
