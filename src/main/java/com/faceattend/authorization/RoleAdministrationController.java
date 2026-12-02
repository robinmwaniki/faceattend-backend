package com.faceattend.authorization;

import com.faceattend.identity.AuthModels.Principal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/users/{userId}/roles")
public class RoleAdministrationController {
  private final RoleAdministrationService roleAdministrationService;

  public RoleAdministrationController(RoleAdministrationService roleAdministrationService) {
    this.roleAdministrationService = roleAdministrationService;
  }

  @PostMapping("/{roleCode}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void assignRole(
      @PathVariable UUID userId,
      @PathVariable String roleCode,
      @AuthenticationPrincipal Principal actor) {
    roleAdministrationService.assignRole(userId, roleCode, actor);
  }

  @DeleteMapping("/{roleCode}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void revokeRole(
      @PathVariable UUID userId,
      @PathVariable String roleCode,
      @AuthenticationPrincipal Principal actor) {
    roleAdministrationService.revokeRole(userId, roleCode, actor);
  }
}
