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

The supported Windows provisioning path is documented in
[KIOSK_ENROLLMENT.md](./KIOSK_ENROLLMENT.md). Only a Super Admin may initiate
or revoke a five-minute, single-use enrollment authorization for a pending
registered kiosk. The Electron main process redeems it over TLS and receives
the credential directly; the React renderer must never receive the credential.

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations` | Create a one-time authorization for a pending kiosk |
| POST | `/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations/{authorizationId}/revoke` | Revoke an unused authorization |
| POST | `/api/v1/kiosk/enrollment/{kioskId}/redeem` | Redeem authorization from the Electron main process |
| GET | `/api/v1/admin/kiosks/{kioskId}/credentials` | List credential metadata only |
| POST | `/api/v1/admin/kiosks/{kioskId}/credentials/{credentialId}/revoke` | Revoke a credential |
| GET | `/api/v1/kiosk/session` | Verify kiosk authentication |

The legacy browser credential issue and rotation endpoints return HTTP 410 and
must not be used. Credential and enrollment authorization responses carry
`Cache-Control: no-store`. The backend stores SHA-256 digests, not raw
authorization or credential values. Enrollment authorizations expire after five
minutes, are single-use, and are bound to one pending kiosk/device pair.
Five failed redemption attempts revoke the authorization.

Kiosk requests include `X-Kiosk-Device-ID`, `X-Kiosk-Credential-ID`,
`X-Kiosk-Secret`, `X-Kiosk-Timestamp`, and `X-Kiosk-Nonce`. Timestamps must be
within five minutes of the backend clock and nonce values are one-time per kiosk.
Only active kiosks with active credentials are accepted. Revoked or suspended
kiosks and replayed nonce values fail closed with HTTP 401.
