package com.faceattend.modules.employee;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.employee.EmployeeModels.EmployeePage;
import com.faceattend.modules.employee.EmployeeModels.EmployeeStatusChangeRequest;
import com.faceattend.modules.employee.EmployeeModels.EmployeeStatusHistoryEntry;
import com.faceattend.modules.employee.EmployeeModels.EmployeeView;
import com.faceattend.modules.employee.EmployeeModels.EmployeeWriteRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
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
@RequestMapping("/api/v1/employees")
@Validated
public class EmployeeController {
  private final EmployeeService employeeService;

  public EmployeeController(EmployeeService employeeService) {
    this.employeeService = employeeService;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public EmployeeView createEmployee(
      @Valid @RequestBody EmployeeWriteRequest request, @AuthenticationPrincipal Principal actor) {
    return employeeService.createEmployee(request, actor);
  }

  @GetMapping
  public EmployeePage listEmployees(
      @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size,
      @RequestParam(required = false) UUID departmentId,
      Authentication authentication) {
    return employeeService.listEmployees(page, size, departmentId, authentication);
  }

  @GetMapping("/{employeeId}")
  public EmployeeView getEmployee(@PathVariable UUID employeeId) {
    return employeeService.getEmployee(employeeId);
  }

  @PutMapping("/{employeeId}")
  public EmployeeView updateEmployee(
      @PathVariable UUID employeeId,
      @Valid @RequestBody EmployeeWriteRequest request,
      @AuthenticationPrincipal Principal actor) {
    return employeeService.updateEmployee(employeeId, request, actor);
  }

  @PutMapping("/{employeeId}/status")
  public EmployeeView changeEmployeeStatus(
      @PathVariable UUID employeeId,
      @Valid @RequestBody EmployeeStatusChangeRequest request,
      @AuthenticationPrincipal Principal actor) {
    return employeeService.changeEmployeeStatus(employeeId, request, actor);
  }

  @GetMapping("/{employeeId}/status-history")
  public List<EmployeeStatusHistoryEntry> getEmployeeStatusHistory(@PathVariable UUID employeeId) {
    return employeeService.getEmployeeStatusHistory(employeeId);
  }

  @PostMapping("/{employeeId}/deactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deactivateEmployee(
      @PathVariable UUID employeeId, @AuthenticationPrincipal Principal actor) {
    employeeService.deactivateEmployee(employeeId, actor);
  }

  @PostMapping("/{employeeId}/reactivate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void reactivateEmployee(
      @PathVariable UUID employeeId, @AuthenticationPrincipal Principal actor) {
    employeeService.reactivateEmployee(employeeId, actor);
  }
}
