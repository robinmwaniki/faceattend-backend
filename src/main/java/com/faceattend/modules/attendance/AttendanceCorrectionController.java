package com.faceattend.modules.attendance;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.AttendanceCorrectionPage;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.AttendanceCorrectionResponse;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.CorrectionStatus;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.CreateAttendanceCorrectionRequest;
import com.faceattend.modules.attendance.AttendanceCorrectionModels.ReviewAttendanceCorrectionRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/attendance-corrections")
@PreAuthorize("@authorizationPolicy.canReviewAttendance(authentication)")
public class AttendanceCorrectionController {
  private final AttendanceCorrectionService service;

  public AttendanceCorrectionController(AttendanceCorrectionService service) {
    this.service = service;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public AttendanceCorrectionResponse request(
      @Valid @RequestBody CreateAttendanceCorrectionRequest request,
      @AuthenticationPrincipal Principal actor) {
    return service.request(request, actor);
  }

  @GetMapping
  public AttendanceCorrectionPage list(
      @RequestParam(required = false) CorrectionStatus status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size) {
    return service.list(status, page, size);
  }

  @GetMapping("/{correctionId}")
  public AttendanceCorrectionResponse get(@PathVariable UUID correctionId) {
    return service.get(correctionId);
  }

  @PostMapping("/{correctionId}/approve")
  public AttendanceCorrectionResponse approve(
      @PathVariable UUID correctionId,
      @Valid @RequestBody ReviewAttendanceCorrectionRequest request,
      @AuthenticationPrincipal Principal reviewer) {
    return service.approve(correctionId, request, reviewer);
  }

  @PostMapping("/{correctionId}/reject")
  public AttendanceCorrectionResponse reject(
      @PathVariable UUID correctionId,
      @Valid @RequestBody ReviewAttendanceCorrectionRequest request,
      @AuthenticationPrincipal Principal reviewer) {
    return service.reject(correctionId, request, reviewer);
  }
}
