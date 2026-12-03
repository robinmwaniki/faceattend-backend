package com.faceattend.modules.department;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class DepartmentModels {
  private DepartmentModels() {}

  public record DepartmentWriteRequest(
      @NotBlank @Size(max = 50) String code,
      @NotBlank @Size(max = 150) String name,
      @Size(max = 500) String description) {}

  public record DepartmentView(
      UUID id, String code, String name, String description, boolean active,
      Instant createdAt, Instant updatedAt) {}

  public record DepartmentPage(
      List<DepartmentView> content, long totalElements, int page, int size, int totalPages) {}
}
