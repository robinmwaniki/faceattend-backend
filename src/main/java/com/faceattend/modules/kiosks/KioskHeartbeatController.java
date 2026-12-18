package com.faceattend.modules.kiosks;

import com.faceattend.modules.kiosks.KioskModels.HeartbeatRequest;
import com.faceattend.modules.kiosks.KioskModels.HeartbeatResponse;
import com.faceattend.modules.kiosks.KioskModels.KioskPrincipal;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/kiosk")
public class KioskHeartbeatController {
  private final KioskHeartbeatService heartbeatService;

  public KioskHeartbeatController(KioskHeartbeatService heartbeatService) {
    this.heartbeatService = heartbeatService;
  }

  @PostMapping("/heartbeat")
  @PreAuthorize("hasAuthority('ROLE_KIOSK')")
  public HeartbeatResponse heartbeat(
      @Valid @RequestBody(required = false) HeartbeatRequest request,
      @AuthenticationPrincipal KioskPrincipal principal) {
    return heartbeatService.record(principal, request);
  }
}
