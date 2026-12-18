package com.faceattend.modules.kiosks;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class KioskModels {
  private KioskModels() {}

  public record KioskPrincipal(UUID kioskId, String deviceId) {}

  public record KioskCredentialResponse(UUID credentialId, String secret, Instant issuedAt) {}

  public record KioskWriteRequest(
      @NotBlank String deviceId, @NotBlank String name, @NotBlank String location) {}

  public enum KioskStatus {
    PENDING,
    ACTIVE,
    SUSPENDED,
    REVOKED
  }

  public record KioskView(
      UUID id,
      String deviceId,
      String name,
      String location,
      KioskStatus status,
      Instant registeredAt,
      Instant activatedAt,
      Instant suspendedAt,
      Instant revokedAt,
      Instant createdAt,
      Instant updatedAt) {}

  public record KioskPage(
      List<KioskView> content, long totalElements, int page, int size, int totalPages) {}
}
