package com.faceattend.modules.reporting;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public final class ScheduledReportModels {
  private ScheduledReportModels() {}

  public enum ScheduleCadence {
    DAILY,
    WEEKLY,
    MONTHLY
  }

  public enum ScheduledReportFormat {
    PDF,
    XLSX
  }

  public record CreateScheduleRequest(
      @NotBlank @Size(max = 120) String name,
      @NotNull ScheduleCadence cadence,
      @NotNull ScheduledReportFormat format,
      @NotNull LocalTime localTime,
      @Min(1) @Max(7) Integer weeklyDay,
      @Min(1) @Max(28) Integer monthlyDay,
      @NotNull @Size(min = 1, max = 20) List<@NotBlank @Email @Size(max = 254) String> recipients,
      UUID employeeReference) {}

  public record ScheduleView(
      UUID id,
      String name,
      ScheduleCadence cadence,
      ScheduledReportFormat format,
      LocalTime localTime,
      String timeZone,
      Integer weeklyDay,
      Integer monthlyDay,
      List<String> recipients,
      UUID employeeReference,
      boolean active,
      Instant nextRunAt) {}
}
