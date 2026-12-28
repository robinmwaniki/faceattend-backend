package com.faceattend.modules.kiosks;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.kiosks.KioskModels.KioskCredentialView;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/kiosks/{kioskId}/credentials")
public class KioskCredentialController {
  private final KioskCredentialService credentialService;

  public KioskCredentialController(KioskCredentialService credentialService) {
    this.credentialService = credentialService;
  }

  @GetMapping
  public List<KioskCredentialView> list(@PathVariable UUID kioskId) {
    return credentialService.list(kioskId);
  }

  @PostMapping
  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @ResponseStatus(HttpStatus.GONE)
  public void issue(@PathVariable UUID kioskId) {
    throw new ResponseStatusException(
        HttpStatus.GONE,
        "Browser credential issuance is disabled; use the approved desktop enrollment flow");
  }

  @PostMapping("/{credentialId}/revoke")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void revoke(
      @PathVariable UUID kioskId,
      @PathVariable UUID credentialId,
      @AuthenticationPrincipal Principal actor) {
    credentialService.revoke(kioskId, credentialId, actor);
  }

  @PostMapping("/{credentialId}/rotate")
  @PreAuthorize("@authorizationPolicy.canManageKiosks(authentication)")
  @ResponseStatus(HttpStatus.GONE)
  public void rotate(@PathVariable UUID kioskId, @PathVariable UUID credentialId) {
    throw new ResponseStatusException(
        HttpStatus.GONE,
        "Browser credential rotation is disabled; use the approved desktop enrollment flow");
  }
}
