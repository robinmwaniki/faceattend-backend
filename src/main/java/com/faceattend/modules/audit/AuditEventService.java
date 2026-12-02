package com.faceattend.modules.audit;

import com.faceattend.modules.audit.AuditEventModels.AuditEventView;
import com.faceattend.modules.audit.AuditEventModels.IntegrityResult;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditEventService {
  private static final String ZERO_HASH = "0".repeat(64);
  private static final Pattern EVENT_CODE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,99}");
  private static final Pattern TARGET_CODE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,59}");
  private static final Pattern OUTCOME = Pattern.compile("SUCCESS|DENIED|FAILURE");

  private final JdbcTemplate jdbc;

  public AuditEventService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional
  public UUID record(
      UUID actorUserId, String eventType, String targetType, UUID targetId, String outcome) {
    validateCode(eventType, EVENT_CODE, "event type");
    validateCode(targetType, TARGET_CODE, "target type");
    validateCode(outcome, OUTCOME, "outcome");

    ChainHead head =
        jdbc.queryForObject(
            "SELECT last_sequence, last_hash FROM audit_chain_head WHERE id = 1 FOR UPDATE",
            (rs, row) -> new ChainHead(rs.getLong("last_sequence"), rs.getString("last_hash")));
    if (head == null) {
      throw new IllegalStateException("Audit chain head is missing");
    }

    long sequence = Math.addExact(head.lastSequence(), 1);
    UUID eventId = UUID.randomUUID();
    Instant occurredAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    String correlationId = MDC.get("correlationId");
    if (correlationId == null || correlationId.isBlank()) {
      correlationId = "internal-" + UUID.randomUUID();
    }
    String previousHash = head.lastHash() == null ? ZERO_HASH : head.lastHash().trim();
    String eventHash =
        hash(
            sequence,
            eventId,
            actorUserId,
            eventType,
            targetType,
            targetId,
            outcome,
            correlationId,
            occurredAt,
            previousHash);

    jdbc.update(
        """
        INSERT INTO audit_event (
          sequence, id, actor_user_id, event_type, target_type, target_id,
          outcome, correlation_id, occurred_at, previous_hash, event_hash
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        sequence,
        eventId,
        actorUserId,
        eventType,
        targetType,
        targetId,
        outcome,
        correlationId,
        java.sql.Timestamp.from(occurredAt),
        previousHash,
        eventHash);
    int updated =
        jdbc.update(
            """
            UPDATE audit_chain_head
            SET last_sequence = ?, last_hash = ?, updated_at = CURRENT_TIMESTAMP
            WHERE id = 1 AND last_sequence = ?
            """,
            sequence,
            eventHash,
            head.lastSequence());
    if (updated != 1) {
      throw new IllegalStateException("Audit chain head changed unexpectedly");
    }
    return eventId;
  }

  @Transactional(readOnly = true)
  public List<AuditEventView> list(int page, int size) {
    long offset = Math.multiplyExact((long) page, size);
    return jdbc.query(
        """
        SELECT sequence, id, actor_user_id, event_type, target_type, target_id,
               outcome, correlation_id, occurred_at
        FROM audit_event
        ORDER BY sequence DESC
        LIMIT ? OFFSET ?
        """,
        (rs, row) ->
            new AuditEventView(
                rs.getLong("sequence"),
                rs.getObject("id", UUID.class),
                rs.getObject("actor_user_id", UUID.class),
                rs.getString("event_type"),
                rs.getString("target_type"),
                rs.getObject("target_id", UUID.class),
                rs.getString("outcome"),
                rs.getString("correlation_id"),
                rs.getTimestamp("occurred_at").toInstant()),
        size,
        offset);
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public IntegrityResult verifyIntegrity() {
    List<AuditRow> rows =
        jdbc.query(
            """
            SELECT sequence, id, actor_user_id, event_type, target_type, target_id,
                   outcome, correlation_id, occurred_at, previous_hash, event_hash
            FROM audit_event
            ORDER BY sequence
            """,
            (rs, row) ->
                new AuditRow(
                    rs.getLong("sequence"),
                    rs.getObject("id", UUID.class),
                    rs.getObject("actor_user_id", UUID.class),
                    rs.getString("event_type"),
                    rs.getString("target_type"),
                    rs.getObject("target_id", UUID.class),
                    rs.getString("outcome"),
                    rs.getString("correlation_id"),
                    rs.getTimestamp("occurred_at").toInstant(),
                    rs.getString("previous_hash").trim(),
                    rs.getString("event_hash").trim()));

    long expectedSequence = 1;
    String expectedPreviousHash = ZERO_HASH;
    for (AuditRow row : rows) {
      if (row.sequence() != expectedSequence || !expectedPreviousHash.equals(row.previousHash())) {
        return new IntegrityResult(false, expectedSequence - 1, "Audit chain sequence is invalid");
      }
      String calculated =
          hash(
              row.sequence(),
              row.id(),
              row.actorUserId(),
              row.eventType(),
              row.targetType(),
              row.targetId(),
              row.outcome(),
              row.correlationId(),
              row.occurredAt(),
              row.previousHash());
      if (!MessageDigest.isEqual(
          calculated.getBytes(StandardCharsets.US_ASCII),
          row.eventHash().getBytes(StandardCharsets.US_ASCII))) {
        return new IntegrityResult(false, expectedSequence - 1, "Audit event hash mismatch");
      }
      expectedPreviousHash = row.eventHash();
      expectedSequence++;
    }

    ChainHead head =
        jdbc.queryForObject(
            "SELECT last_sequence, last_hash FROM audit_chain_head WHERE id = 1",
            (rs, row) -> new ChainHead(rs.getLong("last_sequence"), rs.getString("last_hash")));
    if (head == null
        || head.lastSequence() != rows.size()
        || !expectedPreviousHash.equals(head.lastHash().trim())) {
      return new IntegrityResult(
          false, rows.size(), "Audit chain head does not match the event log");
    }
    return new IntegrityResult(true, rows.size(), "Audit chain is valid");
  }

  private static void validateCode(String value, Pattern pattern, String field) {
    if (value == null || !pattern.matcher(value).matches()) {
      throw new IllegalArgumentException("Invalid audit " + field);
    }
  }

  private static String hash(
      long sequence,
      UUID eventId,
      UUID actorUserId,
      String eventType,
      String targetType,
      UUID targetId,
      String outcome,
      String correlationId,
      Instant occurredAt,
      String previousHash) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      add(digest, Long.toString(sequence));
      add(digest, eventId.toString());
      add(digest, actorUserId == null ? null : actorUserId.toString());
      add(digest, eventType);
      add(digest, targetType);
      add(digest, targetId == null ? null : targetId.toString());
      add(digest, outcome);
      add(digest, correlationId);
      add(digest, occurredAt.toString());
      add(digest, previousHash);
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }

  private static void add(MessageDigest digest, String value) {
    byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
    digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
    digest.update(bytes);
  }

  private record ChainHead(long lastSequence, String lastHash) {}

  private record AuditRow(
      long sequence,
      UUID id,
      UUID actorUserId,
      String eventType,
      String targetType,
      UUID targetId,
      String outcome,
      String correlationId,
      Instant occurredAt,
      String previousHash,
      String eventHash) {}
}
