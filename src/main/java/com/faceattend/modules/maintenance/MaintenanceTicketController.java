package com.faceattend.modules.maintenance;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketCreateRequest;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketPage;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketPriority;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketStatus;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketUpdateRequest;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/maintenance-tickets")
@Validated
public class MaintenanceTicketController {
  private final MaintenanceTicketService ticketService;

  public MaintenanceTicketController(MaintenanceTicketService ticketService) {
    this.ticketService = ticketService;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public TicketView create(
      @Valid @RequestBody TicketCreateRequest request, @AuthenticationPrincipal Principal actor) {
    return ticketService.create(request, actor);
  }

  @GetMapping
  public TicketPage list(
      @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size,
      @RequestParam(required = false) TicketStatus status,
      @RequestParam(required = false) TicketPriority priority,
      @RequestParam(required = false) UUID kioskId) {
    return ticketService.list(page, size, status, priority, kioskId);
  }

  @GetMapping("/{ticketId}")
  public TicketView get(@PathVariable UUID ticketId) {
    return ticketService.get(ticketId);
  }

  @PutMapping("/{ticketId}")
  public TicketView update(
      @PathVariable UUID ticketId,
      @Valid @RequestBody TicketUpdateRequest request,
      @AuthenticationPrincipal Principal actor) {
    return ticketService.update(ticketId, request, actor);
  }

  @PostMapping("/{ticketId}/start")
  public TicketView start(@PathVariable UUID ticketId, @AuthenticationPrincipal Principal actor) {
    return ticketService.start(ticketId, actor);
  }

  @PostMapping("/{ticketId}/resolve")
  public TicketView resolve(@PathVariable UUID ticketId, @AuthenticationPrincipal Principal actor) {
    return ticketService.resolve(ticketId, actor);
  }

  @PostMapping("/{ticketId}/close")
  public TicketView close(@PathVariable UUID ticketId, @AuthenticationPrincipal Principal actor) {
    return ticketService.close(ticketId, actor);
  }
}
