package com.faceattend.modules.reporting;

import static com.faceattend.modules.reporting.AttendanceAnalyticsModels.AttendanceAnalyticsPeriod.DAILY;
import static com.faceattend.modules.reporting.AttendanceAnalyticsModels.AttendanceAnalyticsPeriod.MONTHLY;
import static com.faceattend.modules.reporting.AttendanceAnalyticsModels.AttendanceAnalyticsPeriod.WEEKLY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.faceattend.modules.reporting.AttendanceAnalyticsModels.DepartmentAggregate;
import com.faceattend.modules.reporting.AttendanceAnalyticsModels.PeriodAggregate;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;

class AttendanceAnalyticsServiceTest {
  private JdbcTemplate jdbc;
  private AttendanceAnalyticsService service;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    service = new AttendanceAnalyticsService(jdbc);
  }

  @Test
  void rejectsMissingReversedAndOversizedDateRangesBeforeQuerying() {
    LocalDate start = LocalDate.of(2026, 1, 1);

    assertThatThrownBy(() -> service.aggregate(null, start, DAILY))
        .isInstanceOf(ResponseStatusException.class);
    assertThatThrownBy(() -> service.aggregate(start.plusDays(1), start, DAILY))
        .isInstanceOf(ResponseStatusException.class);
    assertThatThrownBy(() -> service.aggregate(start, start.plusDays(367), DAILY))
        .isInstanceOf(ResponseStatusException.class);

    verifyNoInteractions(jdbc);
  }

  @Test
  void periodEnumMapsOnlySupportedPostgresDateTruncUnits() {
    assertThat(DAILY.dateTruncUnit()).isEqualTo("day");
    assertThat(WEEKLY.dateTruncUnit()).isEqualTo("week");
    assertThat(MONTHLY.dateTruncUnit()).isEqualTo("month");
  }

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void returnsPeriodAndDepartmentAggregatesWithoutEmployeePersonalDetails() {
    LocalDate start = LocalDate.of(2026, 12, 1);
    PeriodAggregate period = new PeriodAggregate(start, 4, 3, 1, 1, 0, 28_800L, 0, 0, 0);
    DepartmentAggregate department =
        new DepartmentAggregate(
            start, UUID.randomUUID(), "ENG", "Engineering", 4, 3, 1, 1, 0, 28_800L, 0, 0, 0);

    doAnswer(
            invocation -> {
              String sql = invocation.getArgument(0);
              if (sql.contains("expected_employee_days")) {
                return List.of();
              }
              return sql.contains("LEFT JOIN LATERAL") ? List.of(department) : List.of(period);
            })
        .when(jdbc)
        .query(anyString(), any(RowMapper.class), any(Object[].class));

    var result = service.aggregate(start, start.plusDays(6), WEEKLY);

    assertThat(result.period()).isEqualTo(WEEKLY);
    assertThat(result.periods()).containsExactly(period);
    assertThat(result.departments()).containsExactly(department);
    verify(jdbc, org.mockito.Mockito.times(4))
        .query(anyString(), any(RowMapper.class), any(Object[].class));
  }
}
