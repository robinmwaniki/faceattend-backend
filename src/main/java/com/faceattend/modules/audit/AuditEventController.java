package com.faceattend.modules.audit;

import com.faceattend.modules.audit.AuditEventModels.AuditEventView;
import com.faceattend.modules.audit.AuditEventModels.IntegrityResult;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/audit-events")
@PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
@Validated
public class AuditEventController {
  private final AuditEventService auditEventService;

  public AuditEventController(AuditEventService auditEventService) {
    this.auditEventService = auditEventService;
  }

  @GetMapping
  public List<AuditEventView> list(
      @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
    return auditEventService.list(page, size);
  }

  @GetMapping("/integrity")
  public IntegrityResult verifyIntegrity() {
    return auditEventService.verifyIntegrity();
  }
}
