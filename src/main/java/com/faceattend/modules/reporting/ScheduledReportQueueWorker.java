package com.faceattend.modules.reporting;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ScheduledReportQueueService {
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");
  private static final String DUE_SCHEDULES =
      """
      SELECT id, cadence, local_time, weekly_day, monthly_day, next_run_at
      FROM attendance_report_schedule
      WHERE active = TRUE AND next_run_at <= CURRENT_TIMESTAMP
      ORDER BY next_run_at, id
      FOR UPDATE SKIP LOCKED
      LIMIT ?
      """;

  private final JdbcTemplate jdbc;
  private final int batchSize;

  ScheduledReportQueueService(
      JdbcTemplate jdbc,
      @Value("${faceattend.reporting.scheduler.batch-size:20}") int batchSize) {
    this.jdbc = jdbc;
    this.batchSize = Math.max(1, Math.min(batchSize, 100));
  }

  @Transactional
  public int materializeDueSchedules() {
    List<DueSchedule> dueSchedules =
        jdbc.query(DUE_SCHEDULES, dueScheduleRowMapper(), batchSize);
    for (DueSchedule schedule : dueSchedules) {
      Period period = periodFor(schedule.cadence(), schedule.nextRunAt());
      jdbc.update(
          """
          INSERT INTO attendance_report_run (
            id, schedule_id, period_start, period_end, status, attempt_count, next_attempt_at
          ) VALUES (?, ?, ?, ?, 'PENDING', 0, CURRENT_TIMESTAMP)
          ON CONFLICT (schedule_id, period_start, period_end) DO NOTHING
          """,
          UUID.randomUUID(),
          schedule.id(),
          java.sql.Date.valueOf(period.start()),
          java.sql.Date.valueOf(period.end()));
      jdbc.update(
          """
          UPDATE attendance_report_schedule
          SET next_run_at = ?, updated_at = CURRENT_TIMESTAMP
          WHERE id = ? AND active = TRUE
          """,
          java.sql.Timestamp.from(nextRunAfter(schedule)),
          schedule.id());
    }
    return dueSchedules.size();
  }

  static Period periodFor(String cadence, Instant dueAt) {
    LocalDate dueDate = dueAt.atZone(BUSINESS_ZONE).toLocalDate();
    return switch (cadence) {
      case "DAILY" -> new Period(dueDate.minusDays(1), dueDate.minusDays(1));
      case "WEEKLY" -> new Period(dueDate.minusDays(7), dueDate.minusDays(1));
      case "MONTHLY" -> {
        YearMonth previousMonth = YearMonth.from(dueDate).minusMonths(1);
        yield new Period(previousMonth.atDay(1), previousMonth.atEndOfMonth());
      }
      default -> throw new IllegalArgumentException("Unsupported scheduled report cadence");
    };
  }

  private static Instant nextRunAfter(DueSchedule schedule) {
    LocalDate dueDate = schedule.nextRunAt().atZone(BUSINESS_ZONE).toLocalDate();
    LocalDate nextDate =
        switch (schedule.cadence()) {
          case "DAILY" -> dueDate.plusDays(1);
          case "WEEKLY" -> dueDate.plusWeeks(1);
          case "MONTHLY" -> dueDate.plusMonths(1).withDayOfMonth(schedule.monthlyDay());
          default -> throw new IllegalArgumentException("Unsupported scheduled report cadence");
        };
    return LocalDateTime.of(nextDate, schedule.localTime())
        .atZone(BUSINESS_ZONE)
        .toInstant();
  }

  private static RowMapper<DueSchedule> dueScheduleRowMapper() {
    return (rs, row) ->
        new DueSchedule(
            rs.getObject("id", UUID.class),
            rs.getString("cadence"),
            rs.getTime("local_time").toLocalTime(),
            rs.getObject("weekly_day", Integer.class),
            rs.getObject("monthly_day", Integer.class),
            rs.getTimestamp("next_run_at").toInstant());
  }

  private record DueSchedule(
      UUID id,
      String cadence,
      LocalTime localTime,
      Integer weeklyDay,
      Integer monthlyDay,
      Instant nextRunAt) {}

  record Period(LocalDate start, LocalDate end) {}
}

@Component
@Profile("!test")
@ConditionalOnProperty(
    prefix = "faceattend.reporting.scheduler", name = "enabled", havingValue = "true")
class ScheduledReportQueueWorker {
  private final ScheduledReportQueueService queueService;

  ScheduledReportQueueWorker(ScheduledReportQueueService queueService) {
    this.queueService = queueService;
  }

  @Scheduled(fixedDelayString = "${faceattend.reporting.scheduler.poll-interval-ms:30000}")
  public void enqueueDueReports() {
    queueService.materializeDueSchedules();
  }
}
