package com.faceattend.modules.kiosks;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class KioskModels {
  private KioskModels() {}

  public record KioskPrincipal(UUID kioskId, String deviceId) {}

  public record KioskCredentialResponse(UUID credentialId, String secret, Instant issuedAt) {}

  public record KioskCredentialView(
      UUID credentialId, Instant issuedAt, Instant revokedAt, boolean active) {}

  public record KioskEnrollmentAuthorizationResponse(
      UUID authorizationId, UUID kioskId, String authorization, Instant expiresAt) {}

  public record KioskEnrollmentRedemptionRequest(
      @NotBlank @Size(max = 100) String deviceId,
      @NotBlank @Pattern(regexp = "^[A-Za-z0-9_-]{43}$") String authorization) {}

  public record HeartbeatRequest(
      @Size(max = 100) @Pattern(regexp = "^(?:[A-Za-z0-9][A-Za-z0-9._+-]{0,99})?$")
          String softwareVersion) {}

  public record HeartbeatResponse(UUID kioskId, Instant lastSeenAt, String softwareVersion) {}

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
      boolean stale,
      Instant lastSeenAt,
      String softwareVersion,
      Instant registeredAt,
      Instant activatedAt,
      Instant suspendedAt,
      Instant revokedAt,
      Instant createdAt,
      Instant updatedAt) {}

  public record KioskPage(
      List<KioskView> content, long totalElements, int page, int size, int totalPages) {}
}
