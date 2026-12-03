package com.faceattend.employee;

import com.faceattend.employee.EmployeeModels.EmployeePage;
import com.faceattend.employee.EmployeeModels.EmployeeRequest;
import com.faceattend.employee.EmployeeModels.EmployeeView;
import com.faceattend.identity.AuthModels.Principal;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/employees")
public class EmployeeController {
  private final EmployeeService employeeService;
  public EmployeeController(EmployeeService employeeService) { this.employeeService = employeeService; }
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public EmployeeView create(@Valid @RequestBody EmployeeRequest request, @AuthenticationPrincipal Principal actor) {
    return employeeService.create(request, actor);
  }
  @GetMapping("/{employeeId}")
  public EmployeeView get(@PathVariable UUID employeeId) { return employeeService.get(employeeId); }
  @GetMapping
  public EmployeePage list(
      @RequestParam(required = false) UUID departmentId,
      @RequestParam(required = false) String search,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "false") boolean includeInactive) {
    return employeeService.list(departmentId, search, page, size, includeInactive);
  }
  @PutMapping("/{employeeId}")
  public EmployeeView update(@PathVariable UUID employeeId, @Valid @RequestBody EmployeeRequest request,
      @AuthenticationPrincipal Principal actor) {
    return employeeService.update(employeeId, request, actor);
  }
  @PatchMapping("/{employeeId}/deactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deactivate(@PathVariable UUID employeeId, @AuthenticationPrincipal Principal actor) {
    employeeService.setActive(employeeId, false, actor);
  }
  @PatchMapping("/{employeeId}/reactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void reactivate(@PathVariable UUID employeeId, @AuthenticationPrincipal Principal actor) {
    employeeService.setActive(employeeId, true, actor);
  }
}
