package com.faceattend.modules.attendance;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class AttendanceModels {
  private AttendanceModels() {}

  public enum AttendanceAction {
    CHECK_IN,
    CHECK_OUT
  }

  public enum AttendanceScheduleStatus {
    SCHEDULED,
    HOLIDAY,
    NON_WORKING_DAY,
    UNASSIGNED
  }

  public record AttendanceChallengeRequest(
      @NotNull UUID employeeReference, @NotNull AttendanceAction action) {}

  public record AttendanceChallengeResponse(
      UUID challengeId, String challengeToken, Instant expiresAt, AttendanceAction action) {}

  public record AttendanceEventRequest(
      @NotNull UUID challengeId,
      @NotNull UUID idempotencyKey,
      @NotBlank @Size(max = 4096) String recognitionAssertion) {}

  public record AttendanceEventResponse(
      UUID eventId,
      UUID employeeReference,
      AttendanceAction action,
      Instant occurredAt,
      UUID kioskReference,
      String correlationId,
      boolean duplicate,
      LocalDate workDate,
      AttendanceScheduleStatus scheduleStatus,
      String shiftScheduleCode,
      String holidayName,
      Integer lateMinutes,
      Integer earlyDepartureMinutes) {}
}
