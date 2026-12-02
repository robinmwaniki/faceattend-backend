package com.faceattend.authorization;

import jakarta.validation.constraints.NotBlank;

public final class RoleModels {
  private RoleModels() {}

  public record RoleAssignmentRequest(@NotBlank String roleCode) {}
}
