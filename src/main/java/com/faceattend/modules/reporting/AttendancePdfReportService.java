package com.faceattend.modules.reporting;

import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionPage;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionStatus;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionSummaryResponse;
import com.faceattend.modules.attendance.AttendanceSessionQueryService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AttendancePdfReportService {
  private static final int PAGE_SIZE = 100;
  private static final int MAX_REPORT_ROWS = 5_000;
  private static final float MARGIN = 32;
  private static final float ROW_HEIGHT = 17;
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");
  private static final DateTimeFormatter DATE_FORMAT =
      DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);
  private static final DateTimeFormatter DATE_TIME_FORMAT =
      DateTimeFormatter.ofPattern("dd MMM HH:mm", Locale.ENGLISH).withZone(BUSINESS_ZONE);
  private static final PDFont FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
  private static final PDFont BOLD_FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
  private static final String[] HEADERS = {
    "Work date",
    "Employee no.",
    "Employee",
    "Check-in (EAT)",
    "Check-out (EAT)",
    "Status",
    "Late",
    "Early",
    "Worked"
  };
  private static final float[] COLUMN_WIDTHS = {62, 78, 118, 94, 94, 48, 48, 52, 70};

  private final AttendanceSessionQueryService sessionQueryService;

  public AttendancePdfReportService(AttendanceSessionQueryService sessionQueryService) {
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
    return renderPdf(fromDate, toDate, employeeReference, status, rows);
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
          HttpStatus.BAD_REQUEST, "PDF report date range cannot exceed 367 days");
    }
  }

  private static byte[] renderPdf(
      LocalDate fromDate,
      LocalDate toDate,
      UUID employeeReference,
      AttendanceSessionStatus status,
      List<AttendanceSessionSummaryResponse> rows) {
    try (PDDocument document = new PDDocument();
        ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      document.getDocumentInformation().setTitle("FaceAttend attendance report");
      document.getDocumentInformation().setAuthor("FaceAttend");
      int index = 0;
      int pageNumber = 1;
      do {
        PDPage page =
            new PDPage(new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()));
        document.addPage(page);
        try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
          float pageHeight = page.getMediaBox().getHeight();
          drawHeader(
              stream,
              pageHeight,
              pageNumber,
              fromDate,
              toDate,
              employeeReference,
              status,
              rows.size());
          float y = pageHeight - 118;
          if (rows.isEmpty()) {
            drawText(
                stream,
                FONT,
                10,
                MARGIN,
                y,
                500,
                "No attendance sessions found for the selected filters.");
          } else {
            drawTableHeader(stream, y);
            y -= ROW_HEIGHT;
            while (index < rows.size() && y > MARGIN + 24) {
              drawRow(stream, rows.get(index), y);
              y -= ROW_HEIGHT;
              index++;
            }
          }
          drawFooter(stream, page.getMediaBox().getWidth(), pageNumber);
        }
        pageNumber++;
      } while (index < rows.size());
      document.save(output);
      return output.toByteArray();
    } catch (IOException exception) {
      throw new IllegalStateException("Unable to generate the attendance PDF report", exception);
    }
  }

  private static void drawHeader(
      PDPageContentStream stream,
      float pageHeight,
      int pageNumber,
      LocalDate fromDate,
      LocalDate toDate,
      UUID employeeReference,
      AttendanceSessionStatus status,
      List<AttendanceSessionSummaryResponse> rows)
      throws IOException {
    long openSessions =
        rows.stream().filter(row -> row.status() == AttendanceSessionStatus.OPEN).count();
    long closedSessions = rows.size() - openSessions;
    long lateMinutes =
        rows.stream()
            .mapToLong(row -> row.lateMinutes() == null ? 0 : row.lateMinutes())
            .sum();
    long earlyMinutes =
        rows.stream()
            .mapToLong(row -> row.earlyDepartureMinutes() == null ? 0 : row.earlyDepartureMinutes())
            .sum();
    long workedSeconds =
        rows.stream()
            .mapToLong(row -> row.workedSeconds() == null ? 0 : row.workedSeconds())
            .sum();
    drawText(stream, BOLD_FONT, 18, MARGIN, pageHeight - 38, 700, "FaceAttend attendance report");
    drawText(
        stream,
        FONT,
        9,
        MARGIN,
        pageHeight - 58,
        700,
        "Generated: " + DATE_TIME_FORMAT.format(java.time.Instant.now()) + " EAT");
    drawText(
        stream,
        FONT,
        9,
        MARGIN,
        pageHeight - 74,
        700,
        "Work dates: "
            + DATE_FORMAT.format(fromDate)
            + " to "
            + DATE_FORMAT.format(toDate)
            + " | Time zone: Africa/Nairobi");
    drawText(
        stream,
        FONT,
        9,
        MARGIN,
        pageHeight - 90,
        700,
        "Employee filter: "
            + (employeeReference == null ? "All employees" : employeeReference)
            + " | Status: "
            + (status == null ? "All statuses" : status.name())
            + " | Sessions: "
            + rows.size());
    drawText(
        stream,
        FONT,
        9,
        MARGIN,
        pageHeight - 106,
        700,
        "Totals: open "
            + openSessions
            + " | closed "
            + closedSessions
            + " | late "
            + lateMinutes
            + "m | early "
            + earlyMinutes
            + "m | worked "
            + formatWorked(workedSeconds));
    drawText(
        stream,
        FONT,
        8,
        MARGIN,
        pageHeight - 122,
        700,
        "Times show effective attendance values; corrections remain auditable in FaceAttend.");
  }

  private static void drawTableHeader(PDPageContentStream stream, float y) throws IOException {
    float x = MARGIN;
    for (int index = 0; index < HEADERS.length; index++) {
      drawText(stream, BOLD_FONT, 7, x + 2, y, COLUMN_WIDTHS[index] - 4, HEADERS[index]);
      x += COLUMN_WIDTHS[index];
    }
    stream.moveTo(MARGIN, y - 5);
    stream.lineTo(MARGIN + totalColumnWidth(), y - 5);
    stream.stroke();
  }

  private static void drawRow(
      PDPageContentStream stream, AttendanceSessionSummaryResponse row, float y)
      throws IOException {
    String[] values = {
      DATE_FORMAT.format(row.workDate()),
      row.employeeNumber(),
      row.firstName() + " " + row.lastName(),
      formatInstant(row.effectiveStartedAt()),
      formatInstant(row.effectiveEndedAt()),
      row.status().name(),
      formatMinutes(row.lateMinutes()),
      formatMinutes(row.earlyDepartureMinutes()),
      formatWorked(row.workedSeconds())
    };
    float x = MARGIN;
    for (int index = 0; index < values.length; index++) {
      drawText(stream, FONT, 7, x + 2, y, COLUMN_WIDTHS[index] - 4, values[index]);
      x += COLUMN_WIDTHS[index];
    }
    stream.moveTo(MARGIN, y - 5);
    stream.lineTo(MARGIN + totalColumnWidth(), y - 5);
    stream.setLineWidth(0.25f);
    stream.stroke();
  }

  private static void drawFooter(PDPageContentStream stream, float pageWidth, int pageNumber)
      throws IOException {
    drawText(stream, FONT, 8, pageWidth - 90, 18, 60, "Page " + pageNumber);
  }

  private static void drawText(
      PDPageContentStream stream,
      PDFont font,
      float fontSize,
      float x,
      float y,
      float maxWidth,
      String value)
      throws IOException {
    String text = fitText(safeText(value), font, fontSize, maxWidth);
    stream.beginText();
    stream.setFont(font, fontSize);
    stream.newLineAtOffset(x, y);
    stream.showText(text);
    stream.endText();
  }

  private static String safeText(String value) throws IOException {
    if (value == null || value.isBlank()) {
      return "-";
    }
    StringBuilder safe = new StringBuilder();
    for (int offset = 0; offset < value.length(); ) {
      int codePoint = value.codePointAt(offset);
      String character = new String(Character.toChars(codePoint));
      try {
        FONT.encode(character);
        safe.append(character);
      } catch (IOException | IllegalArgumentException exception) {
        safe.append('?');
      }
      offset += Character.charCount(codePoint);
    }
    return safe.toString().replaceAll("[\\p{Cntrl}&&[^\\t]]", " ");
  }

  private static String fitText(String value, PDFont font, float fontSize, float maxWidth)
      throws IOException {
    String suffix = "...";
    String text = value;
    while (!text.isEmpty() && font.getStringWidth(text) * fontSize / 1000 > maxWidth) {
      text = text.substring(0, text.length() - 1);
    }
    if (!text.equals(value) && font.getStringWidth(text + suffix) * fontSize / 1000 <= maxWidth) {
      return text + suffix;
    }
    return text;
  }

  private static String formatInstant(java.time.Instant value) {
    return value == null ? "-" : DATE_TIME_FORMAT.format(value);
  }

  private static String formatMinutes(Integer value) {
    return value == null ? "-" : value + "m";
  }

  private static String formatWorked(Long seconds) {
    return seconds == null ? "-" : String.format(Locale.ROOT, "%.1f h", seconds / 3600.0);
  }

  private static float totalColumnWidth() {
    float total = 0;
    for (float width : COLUMN_WIDTHS) {
      total += width;
    }
    return total;
  }
}
