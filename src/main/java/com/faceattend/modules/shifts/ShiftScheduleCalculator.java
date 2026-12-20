package com.faceattend.modules.shifts;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

public final class ShiftScheduleCalculator {
  public static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");

  private ShiftScheduleCalculator() {}

  public static boolean isWorkingDay(int workingDaysMask, DayOfWeek dayOfWeek) {
    return (workingDaysMask & (1 << (dayOfWeek.getValue() - 1))) != 0;
  }

  public static ShiftWindow calculate(
      LocalDate workDate, LocalTime startTime, LocalTime endTime, int gracePeriodMinutes) {
    if (startTime.equals(endTime)) {
      throw new IllegalArgumentException("Shift start and end times must differ");
    }
    if (gracePeriodMinutes < 0) {
      throw new IllegalArgumentException("Grace period cannot be negative");
    }
    boolean overnight = endTime.isBefore(startTime);
    LocalDate endDate = overnight ? workDate.plusDays(1) : workDate;
    Instant startAt = workDate.atTime(startTime).atZone(BUSINESS_ZONE).toInstant();
    Instant endAt = endDate.atTime(endTime).atZone(BUSINESS_ZONE).toInstant();
    Instant graceDeadline = startAt.plusSeconds(gracePeriodMinutes * 60L);
    if (graceDeadline.isAfter(endAt)) {
      throw new IllegalArgumentException("Grace period cannot exceed shift duration");
    }
    return new ShiftWindow(startAt, endAt, graceDeadline, overnight);
  }

  public record ShiftWindow(
      Instant startAt, Instant endAt, Instant graceDeadline, boolean overnight) {}
}
