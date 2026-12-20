package com.faceattend.modules.shifts;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.shifts.ShiftScheduleModels.CompanyHolidayView;
import com.faceattend.modules.shifts.ShiftScheduleModels.CompanyHolidayWriteRequest;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
@RequestMapping("/api/v1/admin/company-holidays")
public class CompanyHolidayController {
  private final CompanyHolidayService service;

  public CompanyHolidayController(CompanyHolidayService service) {
    this.service = service;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public CompanyHolidayView create(
      @Valid @RequestBody CompanyHolidayWriteRequest request,
      @AuthenticationPrincipal Principal actor) {
    return service.createHoliday(request, actor);
  }

  @GetMapping
  public List<CompanyHolidayView> list(
      @RequestParam LocalDate fromDate,
      @RequestParam LocalDate toDate,
      @RequestParam(required = false) UUID departmentId) {
    return service.listHolidays(fromDate, toDate, departmentId);
  }

  @PutMapping("/{holidayId}")
  public CompanyHolidayView update(
      @PathVariable UUID holidayId,
      @Valid @RequestBody CompanyHolidayWriteRequest request,
      @AuthenticationPrincipal Principal actor) {
    return service.updateHoliday(holidayId, request, actor);
  }

  @PostMapping("/{holidayId}/deactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deactivate(
      @PathVariable UUID holidayId, @AuthenticationPrincipal Principal actor) {
    service.deactivateHoliday(holidayId, actor);
  }

  @PostMapping("/{holidayId}/reactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void reactivate(
      @PathVariable UUID holidayId, @AuthenticationPrincipal Principal actor) {
    service.reactivateHoliday(holidayId, actor);
  }
}
