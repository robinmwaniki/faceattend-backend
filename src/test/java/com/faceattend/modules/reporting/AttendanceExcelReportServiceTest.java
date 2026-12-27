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
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class AttendanceExcelReportServiceTest {
  private AttendanceSessionQueryService sessionQueryService;
  private AttendanceExcelReportService service;

  @BeforeEach
  void setUp() {
    sessionQueryService = mock(AttendanceSessionQueryService.class);
    service = new AttendanceExcelReportService(sessionQueryService);
  }

  @Test
  void generatesWorkbookWithReconciledSummaryAndTextSafeEmployeeValues() throws Exception {
    LocalDate workDate = LocalDate.of(2026, 12, 27);
    AttendanceSessionSummaryResponse row = sampleRow(workDate);
    when(sessionQueryService.list(workDate, workDate, null, null, 0, 100))
        .thenReturn(new AttendanceSessionPage(List.of(row), 0, 100, 1, 1));

    byte[] xlsx = service.generate(workDate, workDate, null, null);

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var summary = workbook.getSheet("Summary");
      var attendance = workbook.getSheet("Attendance");
      assertThat(summary.getRow(7).getCell(1).getNumericCellValue()).isEqualTo(1);
      assertThat(summary.getRow(8).getCell(1).getNumericCellValue()).isZero();
      assertThat(summary.getRow(9).getCell(1).getNumericCellValue()).isEqualTo(1);
      assertThat(summary.getRow(10).getCell(1).getNumericCellValue()).isZero();
      assertThat(summary.getRow(11).getCell(1).getNumericCellValue()).isZero();
      assertThat(summary.getRow(12).getCell(1).getNumericCellValue()).isEqualTo(8.0);

      assertThat(attendance.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Work date");
      assertThat(attendance.getRow(1).getCell(0).getStringCellValue()).isEqualTo("2026-12-27");
      assertThat(attendance.getRow(1).getCell(2).getCellType()).isEqualTo(CellType.STRING);
      assertThat(attendance.getRow(1).getCell(2).getStringCellValue())
          .isEqualTo("=HYPERLINK(\"https://example.test\",\"Robin\") Mwaniki");
      assertThat(attendance.getRow(1).getCell(8).getNumericCellValue()).isEqualTo(8.0);
      assertThat(attendance.getSheetName()).isEqualTo("Attendance");
    }
    verify(sessionQueryService).list(workDate, workDate, null, null, 0, 100);
  }

  @Test
  void createsWorkbookWithHeadersWhenNoSessionsMatch() throws Exception {
    LocalDate workDate = LocalDate.of(2026, 12, 27);
    when(sessionQueryService.list(workDate, workDate, null, null, 0, 100))
        .thenReturn(new AttendanceSessionPage(List.of(), 0, 100, 0, 0));

    byte[] xlsx = service.generate(workDate, workDate, null, null);

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      assertThat(workbook.getSheet("Attendance").getLastRowNum()).isZero();
      assertThat(workbook.getSheet("Summary").getRow(7).getCell(1).getNumericCellValue()).isZero();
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
        "=HYPERLINK(\"https://example.test\",\"Robin\")",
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
