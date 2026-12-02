package com.faceattend.identity;

import com.faceattend.identity.AccountRecoveryModels.PasswordResetRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class PasswordResetController {
  private final AccountRecoveryService accountRecoveryService;

  public PasswordResetController(AccountRecoveryService accountRecoveryService) {
    this.accountRecoveryService = accountRecoveryService;
  }

  @PostMapping("/password-reset")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void resetPassword(@Valid @RequestBody PasswordResetRequest request) {
    accountRecoveryService.resetPassword(request.token(), request.newPassword());
  }
}
