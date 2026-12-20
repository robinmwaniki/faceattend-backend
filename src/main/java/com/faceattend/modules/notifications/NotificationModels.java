package com.faceattend.modules.notifications;

import jakarta.validation.constraints.NotNull;

public final class NotificationModels {
  private NotificationModels() {}

  public record EmailPreferenceRequest(@NotNull Boolean enabled) {}

  public record EmailPreferenceResponse(boolean enabled) {}
}
