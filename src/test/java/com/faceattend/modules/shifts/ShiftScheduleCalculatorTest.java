package com.faceattend.modules.shifts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

class ShiftScheduleCalculatorTest {
  @Test
  void usesIsoWeekdaysForWorkingDayResolution() {
    int weekdays = (1 << 0) | (1 << 1) | (1 << 2) | (1 << 3) | (1 << 4);

    assertThat(ShiftScheduleCalculator.isWorkingDay(weekdays, DayOfWeek.MONDAY)).isTrue();
    assertThat(ShiftScheduleCalculator.isWorkingDay(weekdays, DayOfWeek.FRIDAY)).isTrue();
    assertThat(ShiftScheduleCalculator.isWorkingDay(weekdays, DayOfWeek.SATURDAY)).isFalse();
    assertThat(ShiftScheduleCalculator.isWorkingDay(weekdays, DayOfWeek.SUNDAY)).isFalse();
  }

  @Test
  void resolvesOvernightShiftAcrossTheNextNairobiCalendarDate() {
    LocalDate workDate = LocalDate.of(2027, 1, 4);

    ShiftScheduleCalculator.ShiftWindow window =
        ShiftScheduleCalculator.calculate(
            workDate, LocalTime.of(22, 0), LocalTime.of(6, 0), 15);

    assertThat(window.overnight()).isTrue();
    assertThat(window.startAt().atZone(ShiftScheduleCalculator.BUSINESS_ZONE).toLocalDate())
        .isEqualTo(workDate);
    assertThat(window.endAt().atZone(ShiftScheduleCalculator.BUSINESS_ZONE).toLocalDate())
        .isEqualTo(workDate.plusDays(1));
    assertThat(window.graceDeadline()).isEqualTo(window.startAt().plusSeconds(15 * 60L));
  }

  @Test
  void resolvesDayShiftOnTheSameLocalDate() {
    LocalDate workDate = LocalDate.of(2027, 1, 4);

    ShiftScheduleCalculator.ShiftWindow window =
        ShiftScheduleCalculator.calculate(
            workDate, LocalTime.of(8, 0), LocalTime.of(17, 0), 10);

    assertThat(window.overnight()).isFalse();
    assertThat(window.startAt().atZone(ShiftScheduleCalculator.BUSINESS_ZONE).toLocalDate())
        .isEqualTo(workDate);
    assertThat(window.endAt().atZone(ShiftScheduleCalculator.BUSINESS_ZONE).toLocalDate())
        .isEqualTo(workDate);
  }

  @Test
  void rejectsEqualTimesAndGraceLongerThanTheShift() {
    LocalDate workDate = LocalDate.of(2027, 1, 4);

    assertThatThrownBy(
            () ->
                ShiftScheduleCalculator.calculate(
                    workDate, LocalTime.of(8, 0), LocalTime.of(8, 0), 0))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                ShiftScheduleCalculator.calculate(
                    workDate, LocalTime.of(8, 0), LocalTime.of(17, 0), 541))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
