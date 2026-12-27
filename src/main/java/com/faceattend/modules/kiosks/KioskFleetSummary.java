package com.faceattend.modules.kiosks;

import java.time.Instant;

public record KioskFleetSummary(
    long totalKiosks,
    long pendingKiosks,
    long activeKiosks,
    long staleActiveKiosks,
    long suspendedKiosks,
    long revokedKiosks,
    Instant generatedAt) {}
