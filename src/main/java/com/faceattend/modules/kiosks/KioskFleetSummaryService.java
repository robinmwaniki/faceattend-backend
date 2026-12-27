package com.faceattend.modules.kiosks;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class KioskFleetSummaryService {
  private static final Duration STALE_AFTER = Duration.ofMinutes(5);

  private final JdbcTemplate jdbc;

  public KioskFleetSummaryService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional(readOnly = true)
  public KioskFleetSummary getSummary() {
    Instant generatedAt = Instant.now();
    Instant staleBefore = generatedAt.minus(STALE_AFTER);
    List<KioskFleetSummary> summaries =
        jdbc.query(
            """
            SELECT COUNT(*) AS total_kiosks,
                   COUNT(*) FILTER (WHERE status = 'PENDING') AS pending_kiosks,
                   COUNT(*) FILTER (WHERE status = 'ACTIVE') AS active_kiosks,
                   COUNT(*) FILTER (
                     WHERE status = 'ACTIVE'
                       AND (last_seen_at IS NULL OR last_seen_at < ?)
                   ) AS stale_active_kiosks,
                   COUNT(*) FILTER (WHERE status = 'SUSPENDED') AS suspended_kiosks,
                   COUNT(*) FILTER (WHERE status = 'REVOKED') AS revoked_kiosks
            FROM kiosk
            """,
            summaryMapper(generatedAt),
            Timestamp.from(staleBefore));
    return summaries.getFirst();
  }

  private static RowMapper<KioskFleetSummary> summaryMapper(Instant generatedAt) {
    return (rs, row) ->
        new KioskFleetSummary(
            rs.getLong("total_kiosks"),
            rs.getLong("pending_kiosks"),
            rs.getLong("active_kiosks"),
            rs.getLong("stale_active_kiosks"),
            rs.getLong("suspended_kiosks"),
            rs.getLong("revoked_kiosks"),
            generatedAt);
  }
}
