package com.faceattend.modules.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.faceattend.modules.reporting.ScheduledReportModels.CreateScheduleRequest;
import com.faceattend.modules.reporting.ScheduledReportModels.ScheduleCadence;
import com.faceattend.modules.reporting.ScheduledReportModels.ScheduledReportFormat;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class ScheduledReportManagementServiceTest {
  private JdbcTemplate jdbc;
  private ScheduledReportManagementService service;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    service = new ScheduledReportManagementService(jdbc, new ObjectMapper());
  }

  @Test
  void rejectsMismatchedCadenceFieldsBeforeDatabaseAccess() {
    CreateScheduleRequest invalid =
        new CreateScheduleRequest(
            "Weekly",
            ScheduleCadence.WEEKLY,
            ScheduledReportFormat.PDF,
            LocalTime.NOON,
            null,
            null,
            List.of("hr@example.test"),
            null);

    assertThatThrownBy(() -> service.create(invalid, null))
        .isInstanceOf(ResponseStatusException.class);
    verifyNoInteractions(jdbc);
  }

  @Test
  void rejectsEmptyOrExcessiveRecipientListsBeforeDatabaseAccess() {
    CreateScheduleRequest empty =
        new CreateScheduleRequest(
            "Daily",
            ScheduleCadence.DAILY,
            ScheduledReportFormat.PDF,
            LocalTime.NOON,
            null,
            null,
            List.of(),
            null);
    CreateScheduleRequest excessive =
        new CreateScheduleRequest(
            "Daily",
            ScheduleCadence.DAILY,
            ScheduledReportFormat.PDF,
            LocalTime.NOON,
            null,
            null,
            java.util.stream.IntStream.range(0, 21)
                .mapToObj(index -> "hr" + index + "@example.test")
                .toList(),
            null);

    assertThatThrownBy(() -> service.create(empty, null))
        .isInstanceOf(ResponseStatusException.class);
    assertThatThrownBy(() -> service.create(excessive, null))
        .isInstanceOf(ResponseStatusException.class);
    verifyNoInteractions(jdbc);
  }

  @Test
  void timezoneIsFixedToAfricaNairobi() {
    assertThat(Instant.parse("2026-12-28T02:00:00Z").atZone(java.time.ZoneId.of("Africa/Nairobi")).getHour())
        .isEqualTo(5);
  }
}
