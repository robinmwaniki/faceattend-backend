package com.faceattend.identity;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AuthModels {
  private AuthModels() {}

  public record LoginRequest(@NotBlank String username, @NotBlank String password) {}

  public record TokenRequest(@NotBlank String token) {}

  public record AuthResponse(
      String accessToken,
      String tokenType,
      Instant expiresAt,
      UUID userId,
      String username,
      List<String> roles) {}

  public record CurrentUser(UUID userId, String username, List<String> roles) {}

  public record Principal(UUID userId, String username, List<String> roles) {}
}
