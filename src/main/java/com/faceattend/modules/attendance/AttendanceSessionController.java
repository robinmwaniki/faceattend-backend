package com.faceattend.modules.attendance;

import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionPage;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionStatus;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/attendance-sessions")
@PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
public class AttendanceSessionController {
  private final AttendanceSessionQueryService service;

  public AttendanceSessionController(AttendanceSessionQueryService service) {
    this.service = service;
  }

  @GetMapping
  public AttendanceSessionPage list(
      @RequestParam(required = false) LocalDate fromDate,
      @RequestParam(required = false) LocalDate toDate,
      @RequestParam(required = false) UUID employeeReference,
      @RequestParam(required = false) AttendanceSessionStatus status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size) {
    return service.list(fromDate, toDate, employeeReference, status, page, size);
  }
}
