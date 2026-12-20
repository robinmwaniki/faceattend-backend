package com.faceattend.modules.attendance;

import com.faceattend.modules.attendance.AttendanceModels.AttendanceChallengeRequest;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceChallengeResponse;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceEventRequest;
import com.faceattend.modules.attendance.AttendanceModels.AttendanceEventResponse;
import com.faceattend.modules.kiosks.KioskModels.KioskPrincipal;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/kiosk")
public class AttendanceController {
  private final AttendanceService attendanceService;

  public AttendanceController(AttendanceService attendanceService) {
    this.attendanceService = attendanceService;
  }

  @PostMapping("/attendance-challenges")
  @PreAuthorize("hasAuthority('ROLE_KIOSK')")
  public AttendanceChallengeResponse createChallenge(
      @Valid @RequestBody AttendanceChallengeRequest request,
      @AuthenticationPrincipal KioskPrincipal kiosk) {
    return attendanceService.createChallenge(request, kiosk);
  }

  @PostMapping("/attendance-events")
  @PreAuthorize("hasAuthority('ROLE_KIOSK')")
  public AttendanceEventResponse appendEvent(
      @Valid @RequestBody AttendanceEventRequest request,
      @AuthenticationPrincipal KioskPrincipal kiosk) {
    return attendanceService.appendEvent(request, kiosk);
  }
}
