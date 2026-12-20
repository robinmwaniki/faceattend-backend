package com.faceattend.modules.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class AttendancePolicyCalculatorTest {
  private static final Instant GRACE_DEADLINE = Instant.parse("2026-12-21T05:10:00Z");
  private static final Instant SHIFT_END = Instant.parse("2026-12-21T14:00:00Z");

  @Test
  void checkInAtOrBeforeGraceDeadlineIsOnTime() {
    assertThat(
            AttendancePolicyCalculator.lateMinutes(
                GRACE_DEADLINE, GRACE_DEADLINE.minusSeconds(1)))
        .isZero();
    assertThat(AttendancePolicyCalculator.lateMinutes(GRACE_DEADLINE, GRACE_DEADLINE))
        .isZero();
  }

  @Test
  void lateMinutesCountOnlyWholeMinutesAfterGraceDeadline() {
    assertThat(
            AttendancePolicyCalculator.lateMinutes(
                GRACE_DEADLINE, GRACE_DEADLINE.plusSeconds(59)))
        .isZero();
    assertThat(
            AttendancePolicyCalculator.lateMinutes(
                GRACE_DEADLINE, GRACE_DEADLINE.plusSeconds(60)))
        .isEqualTo(1);
    assertThat(
            AttendancePolicyCalculator.lateMinutes(
                GRACE_DEADLINE, GRACE_DEADLINE.plusSeconds(179)))
        .isEqualTo(2);
  }

  @Test
  void checkOutAtOrAfterScheduledEndIsNotEarly() {
    assertThat(AttendancePolicyCalculator.earlyDepartureMinutes(SHIFT_END, SHIFT_END))
        .isZero();
    assertThat(
            AttendancePolicyCalculator.earlyDepartureMinutes(
                SHIFT_END, SHIFT_END.plusSeconds(60)))
        .isZero();
  }

  @Test
  void earlyDepartureCountsWholeMinutesUntilScheduledEnd() {
    assertThat(
            AttendancePolicyCalculator.earlyDepartureMinutes(
                SHIFT_END, SHIFT_END.minusSeconds(59)))
        .isZero();
    assertThat(
            AttendancePolicyCalculator.earlyDepartureMinutes(
                SHIFT_END, SHIFT_END.minusSeconds(60)))
        .isEqualTo(1);
    assertThat(
            AttendancePolicyCalculator.earlyDepartureMinutes(
                SHIFT_END, SHIFT_END.minusSeconds(179)))
        .isEqualTo(2);
  }

  @Test
  void rejectsMissingCalculationInstants() {
    assertThatThrownBy(() -> AttendancePolicyCalculator.lateMinutes(null, SHIFT_END))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AttendancePolicyCalculator.earlyDepartureMinutes(SHIFT_END, null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
