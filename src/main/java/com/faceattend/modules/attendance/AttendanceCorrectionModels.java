package com.faceattend.modules.attendance;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AttendanceCorrectionModels {
  private AttendanceCorrectionModels() {}

  public enum CorrectionField {
    CHECK_IN,
    CHECK_OUT
  }

  public enum CorrectionStatus {
    PENDING,
    APPROVED,
    REJECTED
  }

  public record CreateAttendanceCorrectionRequest(
      @NotNull UUID sessionId,
      @NotNull CorrectionField field,
      @NotNull Instant requestedAt,
      @NotBlank @Size(max = 1000) String reason) {}

  public record ReviewAttendanceCorrectionRequest(@Size(max = 1000) String note) {}

  public record AttendanceCorrectionResponse(
      UUID correctionId,
      UUID sessionId,
      UUID employeeReference,
      CorrectionField field,
      Instant beforeValue,
      Instant requestedValue,
      String reason,
      CorrectionStatus status,
      UUID requestedByUserReference,
      UUID reviewedByUserReference,
      Instant createdAt,
      Instant reviewedAt,
      String reviewNote,
      String correlationId) {}

  public record AttendanceCorrectionPage(
      List<AttendanceCorrectionResponse> content,
      int page,
      int size,
      long totalElements,
      int totalPages) {}
}
