package com.faceattend.modules.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ScheduledReportQueueServiceTest {
  @Test
  void createsDailyPeriodFromPreviousBusinessDay() {
    assertThat(
            ScheduledReportQueueService.periodFor(
                "DAILY", Instant.parse("2026-12-28T02:00:00Z")))
        .isEqualTo(
            new ScheduledReportQueueService.Period(
                java.time.LocalDate.of(2026, 12, 27),
                java.time.LocalDate.of(2026, 12, 27)));
  }

  @Test
  void createsSevenDayWeeklyPeriodEndingBeforeTheScheduledDate() {
    assertThat(
            ScheduledReportQueueService.periodFor(
                "WEEKLY", Instant.parse("2026-12-28T06:30:00Z")))
        .isEqualTo(
            new ScheduledReportQueueService.Period(
                java.time.LocalDate.of(2026, 12, 21),
                java.time.LocalDate.of(2026, 12, 27)));
  }

  @Test
  void createsCompletePreviousCalendarMonth() {
    assertThat(
            ScheduledReportQueueService.periodFor(
                "MONTHLY", Instant.parse("2027-01-01T06:30:00Z")))
        .isEqualTo(
            new ScheduledReportQueueService.Period(
                java.time.LocalDate.of(2026, 12, 1),
                java.time.LocalDate.of(2026, 12, 31)));
  }

  @Test
  void rejectsUnknownCadence() {
    assertThatThrownBy(
            () ->
                ScheduledReportQueueService.periodFor(
                    "YEARLY", Instant.parse("2026-12-28T06:30:00Z")))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
