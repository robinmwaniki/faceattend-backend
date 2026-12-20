package com.faceattend.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class CorrelationIdFilter extends OncePerRequestFilter {
  public static final String HEADER_NAME = "X-Correlation-ID";
  public static final String MDC_KEY = "correlationId";

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    String supplied = request.getHeader(HEADER_NAME);
    String correlationId = normalizeCorrelationId(supplied);
    String previous = MDC.get(MDC_KEY);

    response.setHeader(HEADER_NAME, correlationId);
    MDC.put(MDC_KEY, correlationId);
    try {
      filterChain.doFilter(request, response);
    } finally {
      if (previous == null) {
        MDC.remove(MDC_KEY);
      } else {
        MDC.put(MDC_KEY, previous);
      }
    }
  }

  private static String normalizeCorrelationId(String supplied) {
    if (supplied == null) {
      return UUID.randomUUID().toString();
    }
    try {
      UUID parsed = UUID.fromString(supplied);
      if (parsed.toString().equalsIgnoreCase(supplied)) {
        return parsed.toString();
      }
    } catch (IllegalArgumentException ignored) {
      // Generate a server-owned ID for malformed or unsafe client input.
    }
    return UUID.randomUUID().toString();
  }
}
