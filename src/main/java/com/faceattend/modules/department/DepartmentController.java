package com.faceattend.modules.department;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.department.DepartmentModels.DepartmentPage;
import com.faceattend.modules.department.DepartmentModels.DepartmentView;
import com.faceattend.modules.department.DepartmentModels.DepartmentWriteRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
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
@RequestMapping("/api/v1/departments")
@Validated
public class DepartmentController {
  private final DepartmentService departmentService;

  public DepartmentController(DepartmentService departmentService) {
    this.departmentService = departmentService;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public DepartmentView createDepartment(
      @Valid @RequestBody DepartmentWriteRequest request,
      @AuthenticationPrincipal Principal actor) {
    return departmentService.createDepartment(request, actor);
  }

  @GetMapping
  public DepartmentPage listDepartments(
      @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size,
      @RequestParam(required = false) Boolean active,
      Authentication authentication) {
    return departmentService.listDepartments(page, size, active, authentication);
  }

  @GetMapping("/{departmentId}")
  public DepartmentView getDepartment(@PathVariable UUID departmentId) {
    return departmentService.getDepartment(departmentId);
  }

  @PutMapping("/{departmentId}")
  public DepartmentView updateDepartment(
      @PathVariable UUID departmentId,
      @Valid @RequestBody DepartmentWriteRequest request,
      @AuthenticationPrincipal Principal actor) {
    return departmentService.updateDepartment(departmentId, request, actor);
  }

  @PostMapping("/{departmentId}/deactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deactivateDepartment(
      @PathVariable UUID departmentId, @AuthenticationPrincipal Principal actor) {
    departmentService.deactivateDepartment(departmentId, actor);
  }

  @PostMapping("/{departmentId}/reactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void reactivateDepartment(
      @PathVariable UUID departmentId, @AuthenticationPrincipal Principal actor) {
    departmentService.reactivateDepartment(departmentId, actor);
  }
}
