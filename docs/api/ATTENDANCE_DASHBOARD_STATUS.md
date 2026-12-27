# Attendance dashboard service and kiosk status

## Kiosk fleet summary

`GET /api/v1/admin/attendance-dashboard/kiosk-fleet`

Requires an authenticated Super Admin or HR Manager. The endpoint returns fleet-level counts only; it does not expose device identifiers, names, locations, credentials, software versions or heartbeat timestamps.

| Field | Definition |
|---|---|
| `totalKiosks` | All registered kiosks, regardless of lifecycle state. |
| `pendingKiosks` | Kiosks awaiting activation. |
| `activeKiosks` | Kiosks in the ACTIVE lifecycle state. |
| `staleActiveKiosks` | Active kiosks with no heartbeat or a heartbeat older than five minutes. |
| `suspendedKiosks` | Suspended kiosks. |
| `revokedKiosks` | Revoked kiosks. |
| `generatedAt` | UTC instant at which the summary and five-minute stale cutoff were calculated. |

The stale threshold matches the kiosk fleet view: five minutes. A missing `last_seen_at` is stale only for an active kiosk. Pending, suspended and revoked kiosks are not included in `staleActiveKiosks`.

## Backend service health

The frontend reads the Spring Boot Actuator `/actuator/health` endpoint separately. Health status is not inferred from kiosk heartbeat state, and a reachable API does not imply every kiosk is online.

## Security and operational notes

- The endpoint uses the existing `authorizationPolicy.canReviewAttendance` policy.
- The query returns aggregate counts only; individual kiosk details remain Super Admin-only.
- The endpoint is read-only and does not change kiosk lifecycle state or credentials.
- The five-minute threshold is an operational status indicator, not an SLA or proof that a kiosk can successfully record attendance.
