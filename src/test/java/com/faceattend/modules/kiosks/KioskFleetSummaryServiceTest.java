package com.faceattend.modules.kiosks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class KioskFleetSummaryServiceTest {
  private JdbcTemplate jdbc;
  private KioskFleetSummaryService service;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    service = new KioskFleetSummaryService(jdbc);
  }

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void returnsOnlyAggregateFleetCounts() {
    KioskFleetSummary expected =
        new KioskFleetSummary(8, 1, 4, 2, 2, 1, Instant.parse("2026-12-27T10:00:00Z"));
    doAnswer(invocation -> List.of(expected))
        .when(jdbc)
        .query(anyString(), any(RowMapper.class), any(Object[].class));

    KioskFleetSummary actual = service.getSummary();

    assertThat(actual).isEqualTo(expected);
    verify(jdbc).query(anyString(), any(RowMapper.class), any(Object[].class));
  }
}
