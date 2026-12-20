package com.faceattend.modules.attendance;

import java.time.Duration;
import java.time.Instant;

public final class AttendancePolicyCalculator {
  private AttendancePolicyCalculator() {}

  /**
   * Returns whole minutes elapsed after the scheduled grace deadline.
   * Partial minutes are truncated down; arrivals at or before the deadline are on time.
   */
  public static int lateMinutes(Instant graceDeadline, Instant checkInAt) {
    if (graceDeadline == null || checkInAt == null) {
      throw new IllegalArgumentException("Grace deadline and check-in instant are required");
    }
    return Math.toIntExact(Math.max(0L, Duration.between(graceDeadline, checkInAt).toMinutes()));
  }

  /**
   * Returns whole minutes remaining until the scheduled end.
   * Partial minutes are truncated down; check-outs at or after the end are not early.
   */
  public static int earlyDepartureMinutes(Instant scheduledEnd, Instant checkOutAt) {
    if (scheduledEnd == null || checkOutAt == null) {
      throw new IllegalArgumentException("Scheduled end and check-out instant are required");
    }
    return Math.toIntExact(Math.max(0L, Duration.between(checkOutAt, scheduledEnd).toMinutes()));
  }
}
