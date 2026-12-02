package com.faceattend.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public final class AccountRecoveryModels {
  private AccountRecoveryModels() {}

  public record PasswordResetRequest(
      @NotBlank @Size(min = 32, max = 128) String token,
      @NotBlank @Size(min = 12, max = 128) String newPassword) {}

  public record RecoveryTokenResponse(String token, Instant expiresAt) {}

  public record SessionRevocationResponse(int revokedSessions) {}
}
