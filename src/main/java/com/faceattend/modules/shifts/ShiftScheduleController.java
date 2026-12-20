package com.faceattend.modules.shifts;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.shifts.ShiftScheduleModels.ResolvedShiftView;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftAssignmentCloseRequest;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftAssignmentView;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftAssignmentWriteRequest;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftSchedulePage;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftScheduleView;
import com.faceattend.modules.shifts.ShiftScheduleModels.ShiftScheduleWriteRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/shift-schedules")
@Validated
public class ShiftScheduleController {
  private final ShiftScheduleService service;
  private final ShiftAssignmentService assignments;

  public ShiftScheduleController(
      ShiftScheduleService service, ShiftAssignmentService assignments) {
    this.service = service;
    this.assignments = assignments;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public ShiftScheduleView create(
      @Valid @RequestBody ShiftScheduleWriteRequest request,
      @AuthenticationPrincipal Principal actor) {
    return service.createSchedule(request, actor);
  }

  @GetMapping
  public ShiftSchedulePage list(
      @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size,
      @RequestParam(required = false) Boolean active) {
    return service.listSchedules(page, size, active);
  }

  @GetMapping("/{scheduleId}")
  public ShiftScheduleView get(@PathVariable UUID scheduleId) {
    return service.getSchedule(scheduleId);
  }

  @PutMapping("/{scheduleId}")
  public ShiftScheduleView update(
      @PathVariable UUID scheduleId,
      @Valid @RequestBody ShiftScheduleWriteRequest request,
      @AuthenticationPrincipal Principal actor) {
    return service.updateSchedule(scheduleId, request, actor);
  }

  @PostMapping("/{scheduleId}/deactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deactivate(
      @PathVariable UUID scheduleId, @AuthenticationPrincipal Principal actor) {
    service.deactivateSchedule(scheduleId, actor);
  }

  @PostMapping("/{scheduleId}/reactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void reactivate(
      @PathVariable UUID scheduleId, @AuthenticationPrincipal Principal actor) {
    service.reactivateSchedule(scheduleId, actor);
  }

  @PostMapping("/assignments")
  @ResponseStatus(HttpStatus.CREATED)
  public ShiftAssignmentView createAssignment(
      @Valid @RequestBody ShiftAssignmentWriteRequest request,
      @AuthenticationPrincipal Principal actor) {
    return assignments.createAssignment(request, actor);
  }

  @GetMapping("/assignments")
  public List<ShiftAssignmentView> listAssignments(
      @RequestParam(required = false) UUID employeeId,
      @RequestParam(required = false) UUID departmentId) {
    return assignments.listAssignments(employeeId, departmentId);
  }

  @PostMapping("/assignments/{assignmentId}/close")
  public ShiftAssignmentView closeAssignment(
      @PathVariable UUID assignmentId,
      @Valid @RequestBody ShiftAssignmentCloseRequest request,
      @AuthenticationPrincipal Principal actor) {
    return assignments.closeAssignment(assignmentId, request, actor);
  }

  @GetMapping("/resolve")
  public ResolvedShiftView resolve(
      @RequestParam UUID employeeId, @RequestParam LocalDate workDate) {
    return assignments.resolve(employeeId, workDate);
  }

  @GetMapping("/resolve-at")
  public ResolvedShiftView resolveAt(
      @RequestParam UUID employeeId, @RequestParam Instant at) {
    return assignments.resolveForInstant(employeeId, at);
  }
}
