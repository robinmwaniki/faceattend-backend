package com.faceattend.modules.kiosks;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.kiosks.KioskModels.KioskCredentialResponse;
import com.faceattend.modules.kiosks.KioskModels.KioskEnrollmentAuthorizationResponse;
import com.faceattend.modules.kiosks.KioskModels.KioskEnrollmentRedemptionRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class KioskEnrollmentController {
  private final KioskEnrollmentService enrollmentService;

  public KioskEnrollmentController(KioskEnrollmentService enrollmentService) {
    this.enrollmentService = enrollmentService;
  }

  @PostMapping("/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations")
  @ResponseStatus(HttpStatus.CREATED)
  public KioskEnrollmentAuthorizationResponse initiate(
      @PathVariable UUID kioskId,
      @AuthenticationPrincipal Principal actor,
      HttpServletResponse response) {
    preventCaching(response);
    return enrollmentService.initiate(kioskId, actor);
  }

  @PostMapping("/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations/{authorizationId}/revoke")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void revoke(
      @PathVariable UUID kioskId,
      @PathVariable UUID authorizationId,
      @AuthenticationPrincipal Principal actor) {
    enrollmentService.revoke(kioskId, authorizationId, actor);
  }

  @PostMapping("/api/v1/kiosk/enrollment/{kioskId}/redeem")
  public KioskCredentialResponse redeem(
      @PathVariable UUID kioskId,
      @RequestBody @Valid KioskEnrollmentRedemptionRequest request,
      HttpServletResponse response) {
    preventCaching(response);
    return enrollmentService.redeem(kioskId, request);
  }

  private static void preventCaching(HttpServletResponse response) {
    response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0");
    response.setHeader("Pragma", "no-cache");
    response.setHeader("Referrer-Policy", "no-referrer");
  }
}
