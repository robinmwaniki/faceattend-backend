package com.faceattend.modules.reporting;

import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionPage;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionStatus;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionSummaryResponse;
import com.faceattend.modules.attendance.AttendanceSessionQueryService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AttendanceExcelReportService {
  private static final int PAGE_SIZE = 100;
  private static final int MAX_REPORT_ROWS = 5_000;
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");
  private static final DateTimeFormatter DATE_TIME_FORMAT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT).withZone(BUSINESS_ZONE);
  private static final String[] HEADERS = {
    "Work date",
    "Employee number",
    "Employee",
    "Check-in (Africa/Nairobi)",
    "Check-out (Africa/Nairobi)",
    "Status",
    "Late minutes",
    "Early departure minutes",
    "Worked hours"
  };

  private final AttendanceSessionQueryService sessionQueryService;

  public AttendanceExcelReportService(AttendanceSessionQueryService sessionQueryService) {
    this.sessionQueryService = sessionQueryService;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public byte[] generate(
      LocalDate fromDate,
      LocalDate toDate,
      UUID employeeReference,
      AttendanceSessionStatus status) {
    validateRange(fromDate, toDate);
    AttendanceSessionPage firstPage =
        sessionQueryService.list(fromDate, toDate, employeeReference, status, 0, PAGE_SIZE);
    if (firstPage.totalElements() > MAX_REPORT_ROWS) {
      throw new ResponseStatusException(
          HttpStatus.PAYLOAD_TOO_LARGE,
          "The report exceeds 5,000 attendance sessions. Narrow the date range or filters.");
    }

    List<AttendanceSessionSummaryResponse> rows = new ArrayList<>(firstPage.content());
    for (int page = 1; page < firstPage.totalPages(); page++) {
      rows.addAll(
          sessionQueryService
              .list(fromDate, toDate, employeeReference, status, page, PAGE_SIZE)
              .content());
    }
    return renderWorkbook(fromDate, toDate, employeeReference, status, rows);
  }

  private static void validateRange(LocalDate fromDate, LocalDate toDate) {
    if (fromDate == null || toDate == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "fromDate and toDate are required");
    }
    if (fromDate.isAfter(toDate)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "fromDate must not be after toDate");
    }
    if (ChronoUnit.DAYS.between(fromDate, toDate) > 366) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Excel report date range cannot exceed 367 days");
    }
  }

  private static byte[] renderWorkbook(
      LocalDate fromDate,
      LocalDate toDate,
      UUID employeeReference,
      AttendanceSessionStatus status,
      List<AttendanceSessionSummaryResponse> rows) {
    SXSSFWorkbook workbook = new SXSSFWorkbook(100);
    workbook.setCompressTempFiles(true);
    try (workbook;
        ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      CellStyle headerStyle = createHeaderStyle(workbook);
      CellStyle numberStyle = workbook.createCellStyle();
      numberStyle.setDataFormat(workbook.createDataFormat().getFormat("0"));
      CellStyle hoursStyle = workbook.createCellStyle();
      hoursStyle.setDataFormat(workbook.createDataFormat().getFormat("0.0"));

      writeSummarySheet(workbook, headerStyle, fromDate, toDate, employeeReference, status, rows);
      writeAttendanceSheet(workbook, headerStyle, numberStyle, hoursStyle, rows);
      workbook.write(output);
      return output.toByteArray();
    } catch (IOException exception) {
      throw new IllegalStateException("Unable to generate the attendance Excel report", exception);
    } finally {
      workbook.dispose();
    }
  }

  private static CellStyle createHeaderStyle(Workbook workbook) {
    Font font = workbook.createFont();
    font.setBold(true);
    CellStyle style = workbook.createCellStyle();
    style.setFont(font);
    style.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
    style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
    return style;
  }

  private static void writeSummarySheet(
      Workbook workbook,
      CellStyle headerStyle,
      LocalDate fromDate,
      LocalDate toDate,
      UUID employeeReference,
      AttendanceSessionStatus status,
      List<AttendanceSessionSummaryResponse> rows) {
    Sheet sheet = workbook.createSheet("Summary");
    sheet.setColumnWidth(0, 32 * 256);
    sheet.setColumnWidth(1, 42 * 256);
    writeSummaryRow(sheet, 0, "FaceAttend attendance report", "Value", headerStyle);
    writeSummaryRow(
        sheet, 1, "Generated at (Africa/Nairobi)", DATE_TIME_FORMAT.format(Instant.now()), null);
    writeSummaryRow(sheet, 2, "From date (inclusive)", fromDate.toString(), null);
    writeSummaryRow(sheet, 3, "To date (inclusive)", toDate.toString(), null);
    writeSummaryRow(sheet, 4, "Time zone", "Africa/Nairobi", null);
    writeSummaryRow(
        sheet,
        5,
        "Employee filter",
        employeeReference == null ? "All employees" : employeeReference.toString(),
        null);
    writeSummaryRow(
        sheet, 6, "Status filter", status == null ? "All statuses" : status.name(), null);
    writeSummaryRow(sheet, 7, "Total sessions", rows.size(), null);
    writeSummaryRow(
        sheet,
        8,
        "Open sessions",
        rows.stream().filter(row -> row.status() == AttendanceSessionStatus.OPEN).count(),
        null);
    writeSummaryRow(
        sheet,
        9,
        "Closed sessions",
        rows.stream().filter(row -> row.status() == AttendanceSessionStatus.CLOSED).count(),
        null);
    writeSummaryRow(sheet, 10, "Total late minutes", sumMinutes(rows, true), null);
    writeSummaryRow(sheet, 11, "Total early departure minutes", sumMinutes(rows, false), null);
    writeSummaryRow(sheet, 12, "Total worked hours", sumWorkedHours(rows), null);
    sheet.createFreezePane(0, 1);
  }

  private static void writeSummaryRow(
      Sheet sheet, int rowIndex, String label, Object value, CellStyle headerStyle) {
    Row row = sheet.createRow(rowIndex);
    Cell labelCell = row.createCell(0);
    labelCell.setCellValue(label);
    Cell valueCell = row.createCell(1);
    if (value instanceof Number number) {
      valueCell.setCellValue(number.doubleValue());
    } else {
      valueCell.setCellValue(String.valueOf(value));
    }
    if (headerStyle != null) {
      labelCell.setCellStyle(headerStyle);
      valueCell.setCellStyle(headerStyle);
    }
  }

  private static void writeAttendanceSheet(
      Workbook workbook,
      CellStyle headerStyle,
      CellStyle numberStyle,
      CellStyle hoursStyle,
      List<AttendanceSessionSummaryResponse> rows) {
    Sheet sheet = workbook.createSheet("Attendance");
    Row header = sheet.createRow(0);
    for (int column = 0; column < HEADERS.length; column++) {
      Cell cell = header.createCell(column);
      cell.setCellValue(HEADERS[column]);
      cell.setCellStyle(headerStyle);
    }
    int[] widths = {14, 18, 26, 22, 22, 14, 14, 22, 14};
    for (int column = 0; column < widths.length; column++) {
      sheet.setColumnWidth(column, widths[column] * 256);
    }
    sheet.createFreezePane(0, 1);
    if (!rows.isEmpty()) {
      sheet.setAutoFilter(new CellRangeAddress(0, rows.size(), 0, HEADERS.length - 1));
    }
    for (int index = 0; index < rows.size(); index++) {
      AttendanceSessionSummaryResponse item = rows.get(index);
      Row row = sheet.createRow(index + 1);
      setText(row, 0, item.workDate().toString());
      setText(row, 1, item.employeeNumber());
      setText(row, 2, item.firstName() + " " + item.lastName());
      setText(row, 3, formatInstant(item.effectiveStartedAt()));
      setText(row, 4, formatInstant(item.effectiveEndedAt()));
      setText(row, 5, item.status().name());
      setNumber(row, 6, item.lateMinutes() == null ? 0 : item.lateMinutes(), numberStyle);
      setNumber(
          row,
          7,
          item.earlyDepartureMinutes() == null ? 0 : item.earlyDepartureMinutes(),
          numberStyle);
      setNumber(row, 8, workedHours(item.workedSeconds()), hoursStyle);
    }
  }

  private static void setText(Row row, int column, String value) {
    row.createCell(column).setCellValue(value == null ? "" : value);
  }

  private static void setNumber(Row row, int column, double value, CellStyle style) {
    Cell cell = row.createCell(column);
    cell.setCellValue(value);
    cell.setCellStyle(style);
  }

  private static String formatInstant(Instant value) {
    return value == null ? "" : DATE_TIME_FORMAT.format(value);
  }

  private static long sumMinutes(List<AttendanceSessionSummaryResponse> rows, boolean late) {
    return rows.stream()
        .mapToLong(
            row -> {
              Integer minutes = late ? row.lateMinutes() : row.earlyDepartureMinutes();
              return minutes == null ? 0 : minutes;
            })
        .sum();
  }

  private static double sumWorkedHours(List<AttendanceSessionSummaryResponse> rows) {
    return rows.stream().mapToDouble(row -> workedHours(row.workedSeconds())).sum();
  }

  private static double workedHours(Long seconds) {
    return seconds == null ? 0 : seconds / 3600.0;
  }
}
