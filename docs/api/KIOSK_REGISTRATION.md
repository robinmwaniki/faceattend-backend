# Kiosk registration and identity lifecycle

Super Admin is the only role that may register or manage kiosk identities.

## Endpoints

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/kiosks` | Register a pending kiosk |
| GET | `/api/v1/kiosks?page=0&size=50&status=ACTIVE` | List kiosks with optional status filtering |
| GET | `/api/v1/kiosks/{kioskId}` | Read one kiosk |
| PUT | `/api/v1/kiosks/{kioskId}` | Update name, location, or device identifier |
| POST | `/api/v1/kiosks/{kioskId}/activate` | Move a pending kiosk to active |
| POST | `/api/v1/kiosks/{kioskId}/suspend` | Suspend an active kiosk |
| POST | `/api/v1/kiosks/{kioskId}/reactivate` | Reactivate a suspended kiosk |
| POST | `/api/v1/kiosks/{kioskId}/revoke` | Permanently revoke a kiosk |

## Lifecycle

The state machine is `PENDING -> ACTIVE -> SUSPENDED -> ACTIVE` with `REVOKED`
as a terminal state. Revoked kiosks cannot be updated or reactivated. A revoked
kiosk may originate from any non-revoked state.

Device identifiers are trimmed, converted to uppercase, and unique
case-insensitively. Names and locations are trimmed and limited to 150
characters. Device identifiers are limited to 100 characters.

## Authorization and audit

All write and read operations require an authenticated Super Admin session.
Lifecycle transitions are transactional and append the corresponding tamper-
evident audit event. Audit events contain identifiers and action metadata;
they do not contain credentials or biometric data.

## Failure behavior

| Condition | HTTP result |
|---|---|
| Invalid or malformed request | 400 |
| Unauthenticated request | 401 |
| Caller lacks Super Admin role | 403 |
| Kiosk does not exist | 404 |
| Duplicate normalized device identifier | 409 |
| Invalid lifecycle transition or revoked update | 409 |

This capability defines registration and state only. Device authentication
credentials, heartbeats, and attendance acceptance are separate dependent
features and are not enabled by this issue.
