package com.faceattend.identity;

import com.faceattend.identity.AccountRecoveryModels.RecoveryTokenResponse;
import com.faceattend.identity.AccountRecoveryModels.SessionRevocationResponse;
import com.faceattend.identity.AuthModels.Principal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/users/{userId}")
public class AdminAccountRecoveryController {
  private final AccountRecoveryService accountRecoveryService;

  public AdminAccountRecoveryController(AccountRecoveryService accountRecoveryService) {
    this.accountRecoveryService = accountRecoveryService;
  }

  @PostMapping("/recovery-tokens")
  @ResponseStatus(HttpStatus.CREATED)
  public RecoveryTokenResponse issueRecoveryToken(
      @PathVariable UUID userId, @AuthenticationPrincipal Principal actor) {
    return accountRecoveryService.issueRecoveryToken(userId, actor);
  }

  @PostMapping("/sessions/revoke")
  public SessionRevocationResponse revokeSessions(
      @PathVariable UUID userId, @AuthenticationPrincipal Principal actor) {
    return accountRecoveryService.revokeSessions(userId, actor);
  }

  @PostMapping("/unlock")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void unlockAccount(
      @PathVariable UUID userId, @AuthenticationPrincipal Principal actor) {
    accountRecoveryService.unlockAccount(userId, actor);
  }
}
