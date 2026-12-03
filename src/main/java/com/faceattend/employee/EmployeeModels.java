package com.faceattend.employee;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class EmployeeModels {
  private EmployeeModels() {}
  public record EmployeeRequest(
      @NotBlank @Size(max = 40) @Pattern(regexp = "^[A-Za-z0-9._/-]+$") String employeeNumber,
      @NotBlank @Size(max = 100) String firstName,
      @NotBlank @Size(max = 100) String lastName,
      @Email @Size(max = 254) String workEmail,
      @Size(max = 30) String phoneNumber,
      @NotNull UUID departmentId,
      UUID userAccountId,
      LocalDate hiredAt) {}
  public record EmployeeView(
      UUID id, String employeeNumber, String firstName, String lastName, String workEmail,
      String phoneNumber, UUID departmentId, UUID userAccountId, String employmentStatus,
      LocalDate hiredAt, Instant createdAt, Instant updatedAt, Instant deactivatedAt) {}
  public record EmployeePage(List<EmployeeView> items, int page, int size, long totalElements, int totalPages) {}
}
