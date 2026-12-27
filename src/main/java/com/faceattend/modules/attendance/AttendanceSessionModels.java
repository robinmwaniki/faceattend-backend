package com.faceattend.modules.attendance;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class AttendanceSessionModels {
  private AttendanceSessionModels() {}

  public enum AttendanceSessionStatus {
    OPEN,
    CLOSED
  }

  public record AttendanceSessionSummaryResponse(
      UUID sessionId,
      UUID employeeReference,
      String employeeNumber,
      String firstName,
      String lastName,
      UUID checkInEventId,
      UUID checkOutEventId,
      Instant originalCheckInAt,
      Instant originalCheckOutAt,
      Instant effectiveStartedAt,
      Instant effectiveEndedAt,
      LocalDate workDate,
      String scheduleStatus,
      String shiftScheduleCode,
      Instant scheduledStartAt,
      Instant scheduledEndAt,
      Instant graceDeadlineAt,
      Integer gracePeriodMinutes,
      String holidayName,
      Integer rawLateMinutes,
      Integer lateMinutes,
      Integer rawEarlyDepartureMinutes,
      Integer earlyDepartureMinutes,
      boolean checkInCorrected,
      boolean checkOutCorrected,
      AttendanceSessionStatus status,
      Long workedSeconds) {}

  public record AttendanceSessionPage(
      List<AttendanceSessionSummaryResponse> content,
      int page,
      int size,
      long totalElements,
      int totalPages) {}

  public record EmployeeAttendanceSessionResponse(
      UUID sessionId,
      LocalDate workDate,
      Instant checkInAt,
      Instant checkOutAt,
      String scheduleStatus,
      String shiftScheduleCode,
      Integer lateMinutes,
      Integer earlyDepartureMinutes,
      boolean checkInCorrected,
      boolean checkOutCorrected,
      AttendanceSessionStatus status,
      Long workedSeconds) {}

  public record EmployeeAttendanceSessionPage(
      List<EmployeeAttendanceSessionResponse> content,
      int page,
      int size,
      long totalElements,
      int totalPages) {}
}
