package com.faceattend.modules.shifts;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public final class ShiftScheduleModels {
  private ShiftScheduleModels() {}

  public record ShiftScheduleWriteRequest(
      @NotBlank @Size(max = 50) @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9_-]{0,49}$")
          String code,
      @NotBlank @Size(max = 120) String name,
      @NotNull LocalTime startTime,
      @NotNull LocalTime endTime,
      @NotNull @Min(0) @Max(1440) Integer gracePeriodMinutes,
      @NotEmpty List<@NotNull @Min(1) @Max(7) Integer> workingDays) {}

  public record ShiftScheduleView(
      UUID id,
      String code,
      String name,
      String timeZone,
      LocalTime startTime,
      LocalTime endTime,
      List<Integer> workingDays,
      int gracePeriodMinutes,
      boolean overnight,
      boolean active,
      Instant createdAt,
      Instant updatedAt) {}

  public record ShiftSchedulePage(
      List<ShiftScheduleView> content, long totalElements, int page, int size, int totalPages) {}

  public record ShiftAssignmentWriteRequest(
      @NotNull UUID shiftScheduleId,
      UUID employeeId,
      UUID departmentId,
      @NotNull LocalDate effectiveFrom,
      LocalDate effectiveTo) {}

  public record ShiftAssignmentCloseRequest(@NotNull LocalDate effectiveTo) {}

  public record ShiftAssignmentView(
      UUID id,
      UUID shiftScheduleId,
      String scheduleCode,
      UUID employeeId,
      UUID departmentId,
      LocalDate effectiveFrom,
      LocalDate effectiveTo,
      Instant createdAt,
      Instant updatedAt) {}

  public record CompanyHolidayWriteRequest(
      @NotNull LocalDate holidayDate,
      @NotBlank @Size(max = 120) String name,
      UUID departmentId) {}

  public record CompanyHolidayView(
      UUID id,
      LocalDate holidayDate,
      String name,
      UUID departmentId,
      boolean active,
      Instant createdAt,
      Instant updatedAt) {}

  public record ResolvedShiftView(
      UUID employeeId,
      LocalDate workDate,
      String timeZone,
      boolean holiday,
      String holidayName,
      boolean hasAssignment,
      boolean workingDay,
      boolean scheduled,
      UUID shiftScheduleId,
      String scheduleCode,
      LocalTime startTime,
      LocalTime endTime,
      Instant startAt,
      Instant endAt,
      Instant graceDeadline,
      int gracePeriodMinutes,
      boolean overnight) {}
}
