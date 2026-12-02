package com.faceattend.modules.audit;

import java.time.Instant;
import java.util.UUID;

public final class AuditEventModels {
  private AuditEventModels() {}

  public record AuditEventView(
      long sequence,
      UUID id,
      UUID actorUserId,
      String eventType,
      String targetType,
      UUID targetId,
      String outcome,
      String correlationId,
      Instant occurredAt) {}

  public record IntegrityResult(boolean valid, long verifiedEvents, String message) {}
}
