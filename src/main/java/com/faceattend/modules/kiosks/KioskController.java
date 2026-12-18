package com.faceattend.modules.kiosks;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.kiosks.KioskModels.KioskPage;
import com.faceattend.modules.kiosks.KioskModels.KioskStatus;
import com.faceattend.modules.kiosks.KioskModels.KioskView;
import com.faceattend.modules.kiosks.KioskModels.KioskWriteRequest;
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
@RequestMapping("/api/v1/kiosks")
@Validated
public class KioskController {
  private final KioskService kioskService;

  public KioskController(KioskService kioskService) {
    this.kioskService = kioskService;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public KioskView register(
      @Valid @RequestBody KioskWriteRequest request, @AuthenticationPrincipal Principal actor) {
    return kioskService.register(request, actor);
  }

  @GetMapping
  public KioskPage list(
      @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size,
      @RequestParam(required = false) KioskStatus status) {
    return kioskService.list(page, size, status);
  }

  @GetMapping("/{kioskId}")
  public KioskView get(@PathVariable UUID kioskId) {
    return kioskService.get(kioskId);
  }

  @PutMapping("/{kioskId}")
  public KioskView update(
      @PathVariable UUID kioskId,
      @Valid @RequestBody KioskWriteRequest request,
      @AuthenticationPrincipal Principal actor) {
    return kioskService.update(kioskId, request, actor);
  }

  @PostMapping("/{kioskId}/activate")
  public KioskView activate(@PathVariable UUID kioskId, @AuthenticationPrincipal Principal actor) {
    return kioskService.activate(kioskId, actor);
  }

  @PostMapping("/{kioskId}/suspend")
  public KioskView suspend(@PathVariable UUID kioskId, @AuthenticationPrincipal Principal actor) {
    return kioskService.suspend(kioskId, actor);
  }

  @PostMapping("/{kioskId}/reactivate")
  public KioskView reactivate(
      @PathVariable UUID kioskId, @AuthenticationPrincipal Principal actor) {
    return kioskService.reactivate(kioskId, actor);
  }

  @PostMapping("/{kioskId}/revoke")
  public KioskView revoke(@PathVariable UUID kioskId, @AuthenticationPrincipal Principal actor) {
    return kioskService.revoke(kioskId, actor);
  }
}
