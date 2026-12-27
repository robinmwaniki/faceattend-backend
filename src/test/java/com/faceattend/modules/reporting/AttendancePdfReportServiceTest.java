package com.faceattend.modules.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionPage;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionStatus;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionSummaryResponse;
import com.faceattend.modules.attendance.AttendanceSessionQueryService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class AttendancePdfReportServiceTest {
  private AttendanceSessionQueryService sessionQueryService;
  private AttendancePdfReportService service;

  @BeforeEach
  void setUp() {
    sessionQueryService = mock(AttendanceSessionQueryService.class);
    service = new AttendancePdfReportService(sessionQueryService);
  }

  @Test
  void generatesReadablePdfWithBusinessTimezoneAndAttendanceRows() throws Exception {
    LocalDate workDate = LocalDate.of(2026, 12, 27);
    AttendanceSessionSummaryResponse row = sampleRow(workDate);
    when(sessionQueryService.list(workDate, workDate, null, null, 0, 100))
        .thenReturn(new AttendanceSessionPage(List.of(row), 0, 100, 1, 1));

    byte[] pdf = service.generate(workDate, workDate, null, null);

    try (var document = Loader.loadPDF(pdf)) {
      assertThat(document.getNumberOfPages()).isEqualTo(1);
      String text = new PDFTextStripper().getText(document);
      assertThat(text)
          .contains(
              "FaceAttend attendance report",
              "Africa/Nairobi",
              "EMP-1001",
              "Jane Mwaniki",
              "Sessions: 1",
              "Totals: open 0 | closed 1 | late 0m | early 0m | worked 8.0 h",
              "CLOSED",
              "8.0 h");
    }
    verify(sessionQueryService).list(workDate, workDate, null, null, 0, 100);
  }

  @Test
  void createsAnEmptyReportWhenNoSessionsMatch() throws Exception {
    LocalDate workDate = LocalDate.of(2026, 12, 27);
    when(sessionQueryService.list(workDate, workDate, null, null, 0, 100))
        .thenReturn(new AttendanceSessionPage(List.of(), 0, 100, 0, 0));

    byte[] pdf = service.generate(workDate, workDate, null, null);

    try (var document = Loader.loadPDF(pdf)) {
      String text = new PDFTextStripper().getText(document);
      assertThat(text).contains("No attendance sessions found");
    }
  }

  @Test
  void rejectsReportsLargerThanTheConfiguredSafetyLimit() {
    LocalDate workDate = LocalDate.of(2026, 12, 27);
    when(sessionQueryService.list(workDate, workDate, null, null, 0, 100))
        .thenReturn(new AttendanceSessionPage(List.of(), 0, 100, 5_001, 51));

    assertThatThrownBy(() -> service.generate(workDate, workDate, null, null))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("exceeds 5,000");
  }

  @Test
  void rejectsInvalidOrOverlongDateRanges() {
    LocalDate start = LocalDate.of(2026, 1, 1);

    assertThatThrownBy(() -> service.generate(start.plusDays(1), start, null, null))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("fromDate must not be after toDate");
    assertThatThrownBy(() -> service.generate(start, start.plusDays(367), null, null))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("cannot exceed 367 days");
  }

  private static AttendanceSessionSummaryResponse sampleRow(LocalDate workDate) {
    Instant checkIn = Instant.parse("2026-12-27T06:00:00Z");
    Instant checkOut = Instant.parse("2026-12-27T14:00:00Z");
    return new AttendanceSessionSummaryResponse(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "EMP-1001",
        "Jane",
        "Mwaniki",
        UUID.randomUUID(),
        UUID.randomUUID(),
        checkIn,
        checkOut,
        checkIn,
        checkOut,
        workDate,
        "SCHEDULED",
        "DAY",
        checkIn,
        checkOut,
        checkIn,
        15,
        null,
        0,
        0,
        0,
        0,
        false,
        false,
        AttendanceSessionStatus.CLOSED,
        28_800L);
  }
}
