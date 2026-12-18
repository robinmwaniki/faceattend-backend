package com.faceattend.modules.maintenance;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class MaintenanceModels {
  private MaintenanceModels() {}

  public enum TicketPriority {
    LOW,
    NORMAL,
    HIGH,
    CRITICAL
  }

  public enum TicketStatus {
    OPEN,
    IN_PROGRESS,
    RESOLVED,
    CLOSED
  }

  public record TicketCreateRequest(
      @NotBlank @Size(max = 150) String title,
      @NotBlank @Size(max = 2000) String description,
      UUID kioskId,
      UUID assignedToUserId,
      TicketPriority priority) {}

  public record TicketUpdateRequest(
      @NotBlank @Size(max = 150) String title,
      @NotBlank @Size(max = 2000) String description,
      UUID kioskId,
      UUID assignedToUserId,
      TicketPriority priority) {}

  public record TicketView(
      UUID id,
      String title,
      String description,
      UUID kioskId,
      UUID assignedToUserId,
      TicketPriority priority,
      TicketStatus status,
      UUID createdByUserId,
      UUID resolvedByUserId,
      Instant resolvedAt,
      Instant closedAt,
      Instant createdAt,
      Instant updatedAt) {}

  public record TicketPage(
      List<TicketView> content, long totalElements, int page, int size, int totalPages) {}
}
