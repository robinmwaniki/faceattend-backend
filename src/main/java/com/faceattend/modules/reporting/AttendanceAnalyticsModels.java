package com.faceattend.modules.reporting;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class AttendanceAnalyticsModels {
  private AttendanceAnalyticsModels() {}

  public enum AttendanceAnalyticsPeriod {
    DAILY("day"),
    WEEKLY("week"),
    MONTHLY("month");

    private final String dateTruncUnit;

    AttendanceAnalyticsPeriod(String dateTruncUnit) {
      this.dateTruncUnit = dateTruncUnit;
    }

    public String dateTruncUnit() {
      return dateTruncUnit;
    }
  }

  public record PeriodAggregate(
      LocalDate periodStart,
      long totalSessions,
      long closedSessions,
      long openSessions,
      long lateSessions,
      long earlyDepartureSessions,
      long workedSeconds,
      long expectedEmployeeDays,
      long presentEmployeeDays,
      long absentEmployeeDays) {}

  public record DepartmentAggregate(
      LocalDate periodStart,
      UUID departmentReference,
      String departmentCode,
      String departmentName,
      long totalSessions,
      long closedSessions,
      long openSessions,
      long lateSessions,
      long earlyDepartureSessions,
      long workedSeconds,
      long expectedEmployeeDays,
      long presentEmployeeDays,
      long absentEmployeeDays) {}

  public record AttendanceAnalyticsResponse(
      AttendanceAnalyticsPeriod period,
      LocalDate fromDate,
      LocalDate toDate,
      List<PeriodAggregate> periods,
      List<DepartmentAggregate> departments) {}
}
