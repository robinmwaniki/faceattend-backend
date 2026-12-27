package com.faceattend.modules.reporting;

import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionStatus;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/reports")
@PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
public class AttendanceExcelReportController {
  private static final MediaType XLSX_MEDIA_TYPE =
      MediaType.parseMediaType(
          "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

  private final AttendanceExcelReportService excelReportService;

  public AttendanceExcelReportController(AttendanceExcelReportService excelReportService) {
    this.excelReportService = excelReportService;
  }

  @GetMapping(value = "/attendance.xlsx", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
  public ResponseEntity<byte[]> attendanceExcel(
      @RequestParam LocalDate fromDate,
      @RequestParam LocalDate toDate,
      @RequestParam(required = false) UUID employeeReference,
      @RequestParam(required = false) AttendanceSessionStatus status) {
    byte[] workbook = excelReportService.generate(fromDate, toDate, employeeReference, status);
    String filename =
        "faceattend-attendance-" + fromDate + "-to-" + toDate + ".xlsx";
    return ResponseEntity.ok()
        .contentType(XLSX_MEDIA_TYPE)
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(filename).build().toString())
        .body(workbook);
  }
}
