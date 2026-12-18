# Kiosk registration and identity lifecycle

Super Admin is the only role that may register or manage kiosk identities.

## Endpoints

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/kiosks` | Register a pending kiosk |
| GET | `/api/v1/kiosks?page=0&size=50&status=ACTIVE` | List kiosks with optional status filtering |
| GET | `/api/v1/kiosks/{kioskId}` | Read one kiosk |
| POST | `/api/v1/kiosk/heartbeat` | Record an authenticated kiosk heartbeat |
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

This capability defines kiosk registration, lifecycle state, credential
authentication, credential rotation/revocation, and heartbeat health reporting.
Attendance-event acceptance and biometric processing remain separate features.

## Device request authentication

Super Admin may issue a credential for a pending or active kiosk:

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/admin/kiosks/{kioskId}/credentials` | Issue a one-time raw credential |
| POST | `/api/v1/admin/kiosks/{kioskId}/credentials/{credentialId}/revoke` | Revoke a credential |
| POST | `/api/v1/admin/kiosks/{kioskId}/credentials/{credentialId}/rotate` | Atomically rotate a credential |
| GET | `/api/v1/kiosk/session` | Verify kiosk authentication |

Credential issuance returns a raw secret once. The backend stores only a
SHA-256 digest. The raw secret must be stored by the kiosk runtime in protected
device storage and must never be committed to source or frontend assets.

Kiosk requests include `X-Kiosk-Device-ID`, `X-Kiosk-Credential-ID`,
`X-Kiosk-Secret`, `X-Kiosk-Timestamp`, and `X-Kiosk-Nonce`. Timestamps must be
within five minutes of the backend clock and nonce values are one-time per kiosk.
Only active kiosks with active credentials are accepted. Revoked or suspended
kiosks and replayed nonce values fail closed with HTTP 401.
