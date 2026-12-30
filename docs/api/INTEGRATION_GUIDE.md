# FaceAttend cross-service integration contract

The canonical backend HTTP contract is [openapi.yaml](openapi.yaml). This guide records the trust boundaries and runtime rules that span the backend, frontend and recognition service. If an example here conflicts with OpenAPI or a controller/model, update the contract and implementation together.

## Service ownership

| Component | Owns | Must not do |
|---|---|---|
| Backend | Kiosk credentials, employee eligibility, challenge issuance/consumption, attendance timestamps, event/session persistence, idempotency, audit and notification outbox | Accept identity or attendance timestamps as authoritative from the browser/recognition service |
| Trusted kiosk runtime | Registered kiosk device credential, user interaction, challenge request and event submission | Embed kiosk secrets in a public frontend bundle or decide whether an attendance event is accepted |
| Frontend | HR/admin UI and employee-facing presentation through versioned backend APIs | Treat client-side role checks as authorization or store kiosk secrets/biometric templates |
| Recognition service | Verify backend challenge JWS and, once a separately approved model exists, return a bounded signed recognition assertion | Authenticate HR users, write attendance records, issue timestamps, store biometric data or send notifications |

The recognition repository currently contains challenge-verification and assertion-signing utilities only. It has no image-upload/inference endpoint and recognition remains disabled pending model, licence, privacy, accuracy and security approval.

## Authentication

### HR and administrative APIs

Use the backend-issued bearer token:

`Authorization: Bearer <access-token>`

The backend enforces role and department scope on every request. Frontend route guards are only a usability layer. Employee/department management is restricted by the backend authorization policy; a caller must not infer access from a visible navigation item.

### Kiosk device APIs

The trusted kiosk runtime sends all of these headers over HTTPS:

- `X-Kiosk-Device-ID`
- `X-Kiosk-Credential-ID`
- `X-Kiosk-Secret`
- `X-Kiosk-Timestamp` — ISO-8601 UTC timestamp
- `X-Kiosk-Nonce` — UUID, unique per request

The timestamp must be within five minutes of backend time. A nonce is single-use for that kiosk. Only an active kiosk with a valid, non-revoked credential is accepted. A kiosk secret must remain in protected kiosk runtime storage; never put it in frontend source, browser local storage, query strings, logs or screenshots. After a timeout, retry with a fresh timestamp and a new nonce.

### Windows kiosk provisioning

The intended installed-Windows flow is:

1. A Super Admin registers a kiosk in the `PENDING` state.
2. The authorized admin client requests a short-lived, single-use enrollment
   authorization for that kiosk. The authorization is shown only in the
   controlled provisioning workflow and must not be written to logs, URLs,
   browser storage or support tickets.
3. The operator enters the one-time authorization into the installed kiosk.
   The React renderer passes it through a narrow preload method; it does not
   receive or persist the long-lived kiosk credential.
4. The Electron main process redeems the authorization directly with the
   backend over TLS. Packaged clients must reject plaintext HTTP, redirects and
   cross-origin destinations.
5. The backend returns the kiosk credential once. The Electron main process
   stores it using Windows DPAPI-backed Electron `safeStorage`. The renderer
   receives only non-secret enrollment metadata.
6. The Super Admin separately activates the kiosk. A successfully enrolled
   device remains `PENDING` until activation; enrollment does not authorize
   attendance by itself.

The backend enrollment implementation was merged to `develop` in
[PR #176](https://github.com/robinmwaniki/faceattend-backend/pull/176)
(commit `6d247074cec6d8e101d869a49df0951ef8a219f5`). The frontend provisioning
handoff was subsequently merged in
[PR #61](https://github.com/robinmwaniki/faceattend-frontend/pull/61) and
[PR #67](https://github.com/robinmwaniki/faceattend-frontend/pull/67).
The following routes are implemented in the backend `develop` source; their
production availability is **not confirmed**. Deployment, signed Windows
packaging, physical DPAPI/safeStorage acceptance, TLS/gateway configuration,
and independent security review remain release gates:

- `POST /api/v1/admin/kiosks/{kioskId}/enrollment-authorizations`
- `POST /api/v1/admin/kiosks/{kioskId}/enrollment-authorizations/{authorizationId}/revoke`
- `POST /api/v1/kiosk/enrollment/{kioskId}/redeem`

Authorizations are bound to a pending kiosk/device pair, expire after five
minutes, and are single-use. Failed arbitrary token guesses do not revoke a
legitimate authorization; repeated attempts that prove possession of the
authorization but use the wrong device are bounded and eventually revoke it.
Responses containing authorization or credential material must be non-cacheable.
The backend stores digests, not raw values.

The legacy browser credential issue/rotate endpoints return HTTP 410 in PR #176.
Never restore a browser path that returns a long-lived kiosk secret. If
protected local persistence fails after redemption, keep the kiosk offline and
require secure reprovisioning because the one-time credential cannot be fetched
again. Do not implement session authentication, heartbeat or attendance
submission in the enrollment step itself.

## Attendance trust flow

1. The kiosk runtime calls `POST /api/v1/kiosk/attendance-challenges` with an employee UUID and `CHECK_IN` or `CHECK_OUT` action, using kiosk authentication headers.
2. The backend verifies the active kiosk and employee, checks the session state, creates a one-time challenge and returns a backend-signed EdDSA JWS. The challenge expires after 30 seconds.
3. The recognition service verifies the JWS signature, pinned key ID, issuer, audience, contract version, expiry, kiosk context and action. The employee UUID is taken from the signed challenge claim, never from an untrusted recognition request body.
4. Only after a verified challenge and an approved model outcome may the recognition utility sign the exact bounded assertion contract. It signs only `MATCH` with quality and liveness `PASS`, an allowlisted model version, matching challenge/employee UUIDs and a live challenge. No model is currently approved, so the allowlist is empty and signing fails closed.
5. The kiosk runtime calls `POST /api/v1/kiosk/attendance-events` with `challengeId`, a UUID `idempotencyKey` and the compact recognition assertion. The backend verifies the recognition signature, model allowlist, challenge binding/expiry/consumption, kiosk and employee state, then persists the attendance event and session transition in one PostgreSQL transaction.
6. The backend returns the event UUID, backend timestamp, action, kiosk reference, correlation UUID and duplicate indicator. The recognition service never writes attendance.

### Idempotency and retries

The attendance event request carries `idempotencyKey` in the JSON body; it is not an HTTP header. Use a new UUID for a new logical attendance attempt. If the event request times out, retry the exact same body with the same key. The backend returns the original event for an identical replay and returns `409 Conflict` if that key is reused with a different challenge or assertion. Do not generate a new key merely because the response was lost.

Challenges are short-lived and single-use. If a challenge expires or is consumed, obtain a new challenge. Heartbeat retries must use a fresh nonce and timestamp.

## Kiosk heartbeat and fleet health

- `POST /api/v1/kiosk/heartbeat` requires the same kiosk authentication headers.
- The backend sets `lastSeenAt`; kiosk clients cannot supply the authoritative timestamp or kiosk identity in the body.
- `softwareVersion` is optional and restricted to a 100-character version string using ASCII letters, digits, dots, underscores, plus signs and hyphens. An empty/omitted value preserves the previously reported version.
- Fleet views mark a kiosk stale if it has no heartbeat or its last heartbeat is older than five minutes. Staleness does not automatically suspend or revoke the kiosk.
- A suspended/revoked kiosk cannot reactivate itself by sending a heartbeat.

A 60-second heartbeat interval is a recommended operating target, not a server-enforced schedule.

## HR and admin API surface

The backend OpenAPI contract includes:

- `/api/v1/employees` — paginated employee list and create.
- `/api/v1/employees/{employeeId}` — read and update.
- `/api/v1/employees/{employeeId}/status` and `/status-history`.
- `/api/v1/employees/{employeeId}/deactivate` and `/reactivate`.
- `/api/v1/departments` — paginated list and create.
- `/api/v1/departments/{departmentId}` — read and update.
- `/api/v1/departments/{departmentId}/deactivate` and `/reactivate`.
- `/api/v1/kiosks` and `/api/v1/kiosks/{kioskId}` — kiosk fleet administration and lifecycle.
- `/api/v1/admin/kiosks/{kioskId}/credentials` — credential issue/rotation/revocation.
- `/api/v1/admin/maintenance-tickets` — maintenance ticket administration.
- `/api/v1/me/notification-preferences/email` — the authenticated account's email preference.

Use the OpenAPI schemas for exact fields, pagination bounds and response shapes. Do not duplicate these contracts as hand-written frontend-only types without keeping them aligned.

## Correlation and diagnostics

Every backend response carries `X-Correlation-ID`. A canonical UUID supplied in the request is propagated; a missing or malformed value is replaced with a server-generated UUID. The backend places the value in MDC under `correlationId`, including for kiosk requests rejected by authentication. Log the returned response header with the client request record and provide it when reporting an issue. Do not put secrets, access tokens, kiosk credentials or biometric data in correlation IDs or logs.

Attendance event responses also include a `correlationId` field. It identifies the backend processing trace; it is distinct from the recognition `requestId` and the attendance `idempotencyKey`.

## Timeouts and retry policy

The following are client integration recommendations, not additional server-side enforcement:

- HTTP connect timeout: 3 seconds.
- HTTP response/read timeout: 10 seconds.
- Kiosk heartbeat target interval: 60 seconds; the server stale threshold is five minutes.
- Retry transient network/5xx failures with bounded exponential backoff and jitter.
- Do not automatically retry 400, 403, 404, 409 or 422 without correcting the request or obtaining a new challenge.
- On 401, refresh/reissue the relevant credential through the authorized flow; never loop indefinitely.
- For an attendance event timeout, preserve the exact request body and idempotency key.
- SMTP delivery is asynchronous through the backend PostgreSQL outbox. Attendance APIs do not wait for SMTP. SMTP is disabled by default until deployment secrets are configured.

The kiosk timestamp window is five minutes, the attendance challenge lifetime is 30 seconds, and a signed recognition assertion has a maximum validity of 60 seconds (the recognition signer also caps it at the challenge expiry).

## HTTP errors

The backend uses RFC 9457-style `application/problem+json` responses where defined in OpenAPI. Common status meanings are:

| HTTP status | Meaning | Client action |
|---|---|---|
| 400 | Invalid JSON, validation or pagination input | Correct the request; do not retry unchanged |
| 401 | Missing/invalid bearer or kiosk credentials, expired/replayed kiosk request | Re-authenticate or send a fresh kiosk timestamp/nonce |
| 403 | Authenticated principal lacks the required role or scope | Do not retry; request correct access |
| 404 | Employee, department, kiosk, challenge or ticket does not exist | Refresh the relevant resource |
| 409 | Invalid lifecycle/session transition, consumed/expired challenge or idempotency conflict | Re-read state; for attendance, obtain a new challenge for a new attempt |
| 422 | Recognition assertion or attendance evidence is semantically invalid | Do not retry the same assertion |
| 5xx | Server or dependency failure | Retry only according to the bounded policy above |

The current API contract standardizes HTTP status and Problem Detail fields; clients must not parse human-readable `detail` strings as stable machine codes. A dedicated machine-readable `code` field is not yet part of the v1 error schema.

## Versioning and compatibility

- Backend HTTP routes remain under `/api/v1`; the recognition assertion uses `contractVersion: "1"`.
- Additive optional fields may be introduced within v1 when existing clients can safely ignore them.
- Renaming/removing fields, changing enum meaning, authentication requirements or signature claims is breaking: coordinate backend, frontend and recognition changes in separate reviewed PRs and introduce a new contract version rather than silently changing v1.
- The backend OpenAPI file is authoritative for HTTP routes. Recognition's [service contract](https://github.com/robinmwaniki/faceattend-recognition/blob/develop/docs/SERVICE_CONTRACT.md) and [attendance outcome contract](https://github.com/robinmwaniki/faceattend-recognition/blob/develop/docs/ATTENDANCE_OUTCOME_CONTRACT.md) are authoritative for its signed payload.
- Key IDs and the approved model-version allowlist must match across backend and recognition deployments. Do not provision keys or enable a model until the separate approvals are complete.

## Data minimization

Attendance requests and responses contain UUID references, action, backend timestamps and bounded signed assertions only. Do not return raw frames, embeddings, templates or match scores to the browser. Recognition logs must not contain image bytes, biometric templates, credentials, tokens or assertion payloads. Email notifications use the backend outbox and must not include biometric material.
