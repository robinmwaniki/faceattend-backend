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
public class AttendancePdfReportController {
  private final AttendancePdfReportService pdfReportService;

  public AttendancePdfReportController(AttendancePdfReportService pdfReportService) {
    this.pdfReportService = pdfReportService;
  }

  @GetMapping(value = "/attendance.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
  public ResponseEntity<byte[]> attendancePdf(
      @RequestParam LocalDate fromDate,
      @RequestParam LocalDate toDate,
      @RequestParam(required = false) UUID employeeReference,
      @RequestParam(required = false) AttendanceSessionStatus status) {
    byte[] pdf = pdfReportService.generate(fromDate, toDate, employeeReference, status);
    String filename =
        "faceattend-attendance-" + fromDate + "-to-" + toDate + ".pdf";
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_PDF)
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(filename).build().toString())
        .body(pdf);
  }
}
