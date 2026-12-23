package com.faceattend.modules.attendance;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.attendance.AttendanceSessionModels.AttendanceSessionStatus;
import com.faceattend.modules.attendance.AttendanceSessionModels.EmployeeAttendanceSessionPage;
import java.time.LocalDate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me/attendance-sessions")
@PreAuthorize("hasAuthority('ROLE_EMPLOYEE')")
public class EmployeeAttendanceSessionController {
  private final AttendanceSessionQueryService service;

  public EmployeeAttendanceSessionController(AttendanceSessionQueryService service) {
    this.service = service;
  }

  @GetMapping
  public EmployeeAttendanceSessionPage listOwn(
      @AuthenticationPrincipal Principal principal,
      @RequestParam(required = false) LocalDate fromDate,
      @RequestParam(required = false) LocalDate toDate,
      @RequestParam(required = false) AttendanceSessionStatus status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size) {
    return service.listOwn(principal.userId(), fromDate, toDate, status, page, size);
  }
}
