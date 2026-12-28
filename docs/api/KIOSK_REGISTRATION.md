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

The supported Windows provisioning design is a short-lived, single-use enrollment
authorization redeemed directly by the installed Electron main process. The
React renderer must never receive a long-lived kiosk credential.

The implementation is under review in backend PR
[#176](https://github.com/robinmwaniki/faceattend-backend/pull/176). Until that
PR is merged and deployed, treat the endpoints below as a proposed contract;
do not provision production kiosks through this flow.

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations` | Super Admin creates a five-minute authorization for a pending kiosk |
| POST | `/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations/{authorizationId}/revoke` | Revoke an unused authorization |
| POST | `/api/v1/kiosk/enrollment/{kioskId}/redeem` | Electron main process redeems the authorization |
| GET | `/api/v1/admin/kiosks/{kioskId}/credentials` | List credential metadata only |
| POST | `/api/v1/admin/kiosks/{kioskId}/credentials/{credentialId}/revoke` | Revoke a credential |
| GET | `/api/v1/kiosk/session` | Verify kiosk authentication |

The authorization is bound to one pending kiosk/device pair, expires after five
minutes, and may be redeemed once. Five proven wrong-device attempts revoke it;
arbitrary token guesses do not consume that retry budget. Successful redemption
returns a credential directly to the trusted main process. The backend stores
SHA-256 digests rather than raw authorization or credential values. Sensitive
responses use `Cache-Control: no-store`, `Pragma: no-cache` and
`Referrer-Policy: no-referrer`.

Legacy browser credential issue and rotation endpoints are disabled with HTTP
410 in PR #176. Do not use them or reintroduce raw credential delivery to the
administrator-facing browser.

After redemption, the Electron main process must persist the credential using
Windows-protected storage (DPAPI-backed Electron `safeStorage`). A storage
failure after redemption is a provisioning failure: keep the kiosk offline and
revoke/reprovision through an approved administrative process. Do not log,
display, copy, cache or send the credential through renderer IPC.

Kiosk requests include `X-Kiosk-Device-ID`, `X-Kiosk-Credential-ID`,
`X-Kiosk-Secret`, `X-Kiosk-Timestamp`, and `X-Kiosk-Nonce`. Timestamps must
be within five minutes of the backend clock and nonce values are one-time per
kiosk. Only active kiosks with active credentials are accepted. Revoked or
suspended kiosks and replayed nonce values fail closed with HTTP 401.
