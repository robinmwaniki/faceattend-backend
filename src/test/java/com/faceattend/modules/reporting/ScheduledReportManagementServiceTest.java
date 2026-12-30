package com.faceattend.modules.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.reporting.ScheduledReportModels.CreateScheduleRequest;
import com.faceattend.modules.reporting.ScheduledReportModels.ScheduleCadence;
import com.faceattend.modules.reporting.ScheduledReportModels.ScheduledReportFormat;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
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
  @SuppressWarnings({"unchecked", "rawtypes"})
  void rejectsRecipientsThatAreNotActiveHrOrSuperAdminAccounts() {
    CreateScheduleRequest request =
        new CreateScheduleRequest(
            "Daily",
            ScheduleCadence.DAILY,
            ScheduledReportFormat.PDF,
            LocalTime.NOON,
            null,
            null,
            List.of("external@example.test"),
            null);
    doReturn(List.of()).when(jdbc).query(anyString(), any(RowMapper.class));

    assertThatThrownBy(
            () ->
                service.create(
                    request,
                    new Principal(java.util.UUID.randomUUID(), "hr-admin", List.of("HR_MANAGER"))))
        .isInstanceOf(ResponseStatusException.class);
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void rejectsCaseInsensitiveDuplicateAuthorizedRecipientsBeforeCreatingSchedule() {
    CreateScheduleRequest request =
        new CreateScheduleRequest(
            "Daily",
            ScheduleCadence.DAILY,
            ScheduledReportFormat.PDF,
            LocalTime.NOON,
            null,
            null,
            List.of("hr@example.test", "HR@EXAMPLE.TEST"),
            null);
    doReturn(List.of("hr@example.test")).when(jdbc).query(anyString(), any(RowMapper.class));

    assertThatThrownBy(
            () ->
                service.create(
                    request,
                    new Principal(java.util.UUID.randomUUID(), "hr-admin", List.of("HR_MANAGER"))))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("recipients must be unique");
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test
  void calculatesDailyNextRunInAfricaNairobiAndSkipsElapsedOccurrence() {
    CreateScheduleRequest request =
        new CreateScheduleRequest(
            "Daily",
            ScheduleCadence.DAILY,
            ScheduledReportFormat.PDF,
            LocalTime.of(5, 0),
            null,
            null,
            List.of("hr@example.test"),
            null);

    Instant now = Instant.parse("2026-12-28T02:00:00Z");
    assertThat(ScheduledReportManagementService.calculateNextRun(request, now))
        .isEqualTo(Instant.parse("2026-12-29T02:00:00Z"));
  }

  @Test
  void calculatesWeeklyAndMonthlyNextRunsUsingConfiguredBusinessDay() {
    CreateScheduleRequest weekly =
        new CreateScheduleRequest(
            "Weekly",
            ScheduleCadence.WEEKLY,
            ScheduledReportFormat.PDF,
            LocalTime.of(9, 30),
            1,
            null,
            List.of("hr@example.test"),
            null);
    CreateScheduleRequest monthly =
        new CreateScheduleRequest(
            "Monthly",
            ScheduleCadence.MONTHLY,
            ScheduledReportFormat.XLSX,
            LocalTime.of(9, 30),
            null,
            1,
            List.of("hr@example.test"),
            null);

    Instant now = Instant.parse("2026-12-27T06:00:00Z");
    assertThat(ScheduledReportManagementService.calculateNextRun(weekly, now))
        .isEqualTo(Instant.parse("2026-12-28T06:30:00Z"));
    assertThat(ScheduledReportManagementService.calculateNextRun(monthly, now))
        .isEqualTo(Instant.parse("2027-01-01T06:30:00Z"));
  }
}
