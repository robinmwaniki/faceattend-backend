package com.faceattend.identity;

import com.faceattend.identity.AuthModels.AuthResponse;
import com.faceattend.identity.AuthModels.CurrentUser;
import com.faceattend.identity.AuthModels.LoginRequest;
import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.identity.AuthModels.TokenRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
  private final AuthService authService;

  public AuthController(AuthService authService) {
    this.authService = authService;
  }

  @PostMapping("/login")
  public AuthResponse login(@Valid @RequestBody LoginRequest request) {
    return authService.login(request.username(), request.password());
  }

  @PostMapping("/refresh")
  public AuthResponse refresh(@Valid @RequestBody TokenRequest request) {
    return authService.refresh(request.token());
  }

  @DeleteMapping("/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void logout(
      @org.springframework.web.bind.annotation.RequestHeader("Authorization") String header) {
    if (header.startsWith("Bearer ")) authService.logout(header.substring(7).trim());
  }

  @GetMapping("/me")
  public CurrentUser me(@AuthenticationPrincipal Principal principal) {
    return authService.currentUser(principal);
  }
}
