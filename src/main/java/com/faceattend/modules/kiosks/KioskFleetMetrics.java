package com.faceattend.modules.kiosks;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class KioskFleetMetrics {
  public KioskFleetMetrics(MeterRegistry registry, JdbcTemplate jdbc) {
    Gauge.builder("faceattend.kiosks.active", () -> countActive(jdbc))
        .description("Number of kiosks currently active")
        .register(registry);
    Gauge.builder("faceattend.kiosks.stale", () -> countStale(jdbc))
        .description("Number of active kiosks with no heartbeat within five minutes")
        .register(registry);
  }

  private static double countActive(JdbcTemplate jdbc) {
    Integer count =
        jdbc.queryForObject("SELECT COUNT(*) FROM kiosk WHERE status = 'ACTIVE'", Integer.class);
    return count == null ? 0 : count;
  }

  private static double countStale(JdbcTemplate jdbc) {
    java.sql.Timestamp staleBefore =
        java.sql.Timestamp.from(Instant.now().minus(Duration.ofMinutes(5)));
    Integer count =
        jdbc.queryForObject(
            """
            SELECT COUNT(*)
            FROM kiosk
            WHERE status = 'ACTIVE'
              AND (last_seen_at IS NULL OR last_seen_at < ?)
            """,
            Integer.class,
            staleBefore);
    return count == null ? 0 : count;
  }
}
