package com.faceattend.modules.reporting;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.reporting.ScheduledReportModels.CreateScheduleRequest;
import com.faceattend.modules.reporting.ScheduledReportModels.ScheduleView;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/report-schedules")
public class ScheduledReportManagementController {
  private final ScheduledReportManagementService service;

  public ScheduledReportManagementController(ScheduledReportManagementService service) {
    this.service = service;
  }

  @GetMapping
  public List<ScheduleView> list() {
    return service.list();
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public ScheduleView create(
      @Valid @RequestBody CreateScheduleRequest request,
      @AuthenticationPrincipal Principal actor) {
    return service.create(request, actor);
  }

  @PostMapping("/{scheduleId}/deactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deactivate(
      @PathVariable UUID scheduleId, @AuthenticationPrincipal Principal actor) {
    service.deactivate(scheduleId, actor);
  }
}
