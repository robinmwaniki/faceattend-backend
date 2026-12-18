package com.faceattend.modules.kiosks;

import com.faceattend.modules.kiosks.KioskModels.KioskPrincipal;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/kiosk")
public class KioskSessionController {
  @GetMapping("/session")
  @PreAuthorize("hasAuthority('ROLE_KIOSK')")
  public KioskSession session(@AuthenticationPrincipal KioskPrincipal principal) {
    return new KioskSession(principal.kioskId(), principal.deviceId());
  }

  public record KioskSession(UUID kioskId, String deviceId) {}
}
