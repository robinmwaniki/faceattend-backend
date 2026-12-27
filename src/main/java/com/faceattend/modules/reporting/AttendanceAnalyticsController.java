package com.faceattend.modules.reporting;

import com.faceattend.modules.reporting.AttendanceAnalyticsModels.AttendanceAnalyticsPeriod;
import com.faceattend.modules.reporting.AttendanceAnalyticsModels.AttendanceAnalyticsResponse;
import java.time.LocalDate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/attendance-analytics")
@PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
public class AttendanceAnalyticsController {
  private final AttendanceAnalyticsService service;

  public AttendanceAnalyticsController(AttendanceAnalyticsService service) {
    this.service = service;
  }

  @GetMapping
  public AttendanceAnalyticsResponse aggregate(
      @RequestParam LocalDate fromDate,
      @RequestParam LocalDate toDate,
      @RequestParam(defaultValue = "DAILY") AttendanceAnalyticsPeriod period) {
    return service.aggregate(fromDate, toDate, period);
  }
}
