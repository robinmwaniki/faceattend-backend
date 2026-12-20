package com.faceattend.modules.notifications;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.notifications.NotificationModels.EmailPreferenceRequest;
import com.faceattend.modules.notifications.NotificationModels.EmailPreferenceResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me/notification-preferences")
@PreAuthorize("isAuthenticated()")
public class NotificationPreferenceController {
  private final NotificationPreferenceService preferences;

  public NotificationPreferenceController(NotificationPreferenceService preferences) {
    this.preferences = preferences;
  }

  @GetMapping("/email")
  public EmailPreferenceResponse getEmailPreference(
      @AuthenticationPrincipal Principal principal) {
    return new EmailPreferenceResponse(preferences.emailEnabled(principal.userId()));
  }

  @PutMapping("/email")
  public EmailPreferenceResponse updateEmailPreference(
      @Valid @RequestBody EmailPreferenceRequest request,
      @AuthenticationPrincipal Principal principal) {
    return new EmailPreferenceResponse(
        preferences.setEmailEnabled(principal.userId(), request.enabled()));
  }
}
