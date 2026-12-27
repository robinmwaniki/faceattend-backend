package com.faceattend.modules.kiosks;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/attendance-dashboard")
@PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
public class AttendanceDashboardStatusController {
  private final KioskFleetSummaryService kioskFleetSummaryService;

  public AttendanceDashboardStatusController(KioskFleetSummaryService kioskFleetSummaryService) {
    this.kioskFleetSummaryService = kioskFleetSummaryService;
  }

  @GetMapping("/kiosk-fleet")
  public KioskFleetSummary kioskFleetSummary() {
    return kioskFleetSummaryService.getSummary();
  }
}
