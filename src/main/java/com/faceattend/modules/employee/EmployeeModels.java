package com.faceattend.modules.employee;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class EmployeeModels {
  private EmployeeModels() {}

  public record EmployeeWriteRequest(
      @NotBlank @Size(max = 50) String employeeNumber,
      @NotBlank @Size(max = 100) String firstName,
      @NotBlank @Size(max = 100) String lastName,
      @Email @Size(max = 254) String workEmail,
      @Size(max = 30) String phone,
      @NotNull UUID departmentId,
      UUID userAccountId,
      @NotNull LocalDate hireDate) {}

  public enum EmploymentStatus {
    ACTIVE,
    ON_LEAVE,
    SUSPENDED,
    INACTIVE,
    TERMINATED
  }

  public record EmployeeStatusChangeRequest(
      @NotNull EmploymentStatus status, @NotBlank @Size(max = 500) String reason) {}

  public record EmployeeStatusHistoryEntry(
      UUID id,
      EmploymentStatus previousStatus,
      EmploymentStatus newStatus,
      Instant effectiveAt,
      String reason,
      UUID changedByUserId,
      Instant createdAt) {}

  public record EmployeeView(
      UUID id,
      String employeeNumber,
      String firstName,
      String lastName,
      String workEmail,
      String phone,
      UUID departmentId,
      String departmentName,
      UUID userAccountId,
      LocalDate hireDate,
      boolean active,
      EmploymentStatus employmentStatus,
      Instant deactivatedAt,
      Instant createdAt,
      Instant updatedAt) {}

  public record EmployeePage(
      List<EmployeeView> content, long totalElements, int page, int size, int totalPages) {}
}
