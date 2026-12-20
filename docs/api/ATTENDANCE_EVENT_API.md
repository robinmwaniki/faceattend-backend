# Kiosk attendance event API

**Status:** Backend challenge/event APIs and immutable event persistence are implemented. Attendance remains fail-closed until signing keys and an approved recognition model are provisioned. Schedule-derived punctuality outcomes are persisted from the shift snapshot at check-in; approved exception/correction integration remains tracked separately in issue #47.

## Trust and authority

- The Java backend authenticates the registered kiosk using the existing kiosk credential, timestamp and one-time nonce filter.
- The backend derives the kiosk ID from the authenticated `KioskPrincipal`. A request body or query parameter must never select a kiosk identity.
- The backend resolves the opaque employee reference to an active employee and applies attendance-state and policy checks.
- The backend assigns the authoritative event timestamp using its UTC clock. Client timestamps are not accepted.
- The backend issues a short-lived, signed challenge bound to the authenticated kiosk, resolved employee, allowed action and expiry.
- The recognition service verifies the backend-issued challenge, processes only bounded image input, and returns a signed, bounded recognition assertion to the trusted kiosk runtime. It does not authenticate as a kiosk, call attendance-write endpoints, choose timestamps or write attendance records.
- The kiosk runtime forwards the recognition assertion to the backend. The backend verifies the recognition-service signature and challenge binding; it never trusts a kiosk-supplied boolean, score or unsigned recognition outcome.

## Flow

1. The authenticated kiosk requests an attendance challenge for an opaque employee reference and an allowed action.
2. The backend validates employee eligibility, generates an unpredictable challenge identifier and signed challenge envelope, and binds it to the authenticated kiosk, employee, action and short expiry.
3. The trusted kiosk runtime submits the signed challenge envelope and bounded image payload to the recognition service. The recognition service verifies the backend signature, expiry, supported request version and size/media constraints. Recognition remains disabled until the exact model, licence, privacy controls and liveness capability have been approved.
4. When enabled, the recognition service returns a signed assertion to the kiosk runtime. The assertion contains only bounded outcome metadata; no raw image or embedding is returned.
5. The kiosk submits the challenge ID, signed recognition assertion and client-generated idempotency key to the backend attendance-event endpoint.
6. The backend verifies the recognition-service signature, assertion expiry, challenge binding, one-time consumption, employee eligibility and current attendance state in one transaction. It appends an immutable event and returns the original result for a safe retry using the same idempotency key.

## Endpoints

All backend endpoints below require the existing registered-kiosk authentication headers.

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/kiosk/attendance-challenges` | Create a short-lived, kiosk-bound signed recognition challenge |
| POST | `/api/v1/kiosk/attendance-events` | Verify a recognition assertion and append a check-in/out event |

The recognition service has a separate future challenge-processing contract. It must not expose an attendance-write endpoint.

### Create challenge request

```json
{
  "employeeReference": "opaque-employee-reference",
  "action": "CHECK_IN"
}
```

Allowed actions are `CHECK_IN` and `CHECK_OUT`. The employee reference is an opaque backend-issued identifier; the API must not accept names, email addresses or arbitrary employee identity claims as proof.

### Create challenge response

```json
{
  "challengeId": "backend-issued-uuid",
  "challengeToken": "backend-signed-short-lived-token",
  "expiresAt": "2026-12-20T14:00:30Z",
  "action": "CHECK_IN"
}
```

The signed token binds the challenge ID, authenticated kiosk, resolved employee, action, issue time, expiry and contract version. It expires 30 seconds after issue and is single-use. The challenge response is not itself proof of successful recognition.

### Recognition assertion (recognition service to kiosk runtime)

```json
{
  "assertion": "recognition-service-signed-assertion",
  "contractVersion": "1",
  "requestId": "request-correlation-uuid",
  "challengeId": "backend-issued-uuid",
  "employeeReference": "opaque-employee-reference",
  "modelVersion": "approved-model-version",
  "quality": "PASS",
  "match": "MATCH",
  "liveness": "PASS",
  "issuedAt": "2026-12-20T13:55:00Z",
  "expiresAt": "2026-12-20T13:55:20Z"
}
```

The signed assertion binds every field above. The values are illustrative schema values, not an enabled recognition decision. Field names and values align with the recognition service's `RecognitionOutcome` contract in `faceattend-recognition/docs/ATTENDANCE_OUTCOME_CONTRACT.md`: version `1`, UTC `issuedAt`/`expiresAt` (maximum 60-second validity), and `PASS`/`FAIL`/`UNAVAILABLE` assessment outcomes. The `requestId`, `challengeId` and `employeeReference` must match the backend's challenge/request context; the recognition service may not substitute another employee reference. The backend must verify the signature against a pinned trusted key and must not rely on unsigned fields in the kiosk request. A missing, expired, malformed or untrusted assertion fails closed.

### Append event request

```json
{
  "challengeId": "backend-issued-uuid",
  "idempotencyKey": "client-generated-uuid",
  "recognitionAssertion": "recognition-service-signed-assertion"
}
```

The kiosk does not supply `kioskId`, employee name, event timestamp, recognition score, unsigned match/liveness decisions, image bytes or embeddings. The signed assertion is verified by the backend and is not itself a substitute for backend employee, kiosk or attendance-state checks.

### Append event response

```json
{
  "eventId": "backend-generated-uuid",
  "employeeReference": "opaque-employee-reference",
  "action": "CHECK_IN",
  "occurredAt": "2026-12-20T13:55:00Z",
  "kioskReference": "opaque-kiosk-reference",
  "correlationId": "request-correlation-id",
  "duplicate": false,
  "workDate": "2026-12-20",
  "scheduleStatus": "SCHEDULED",
  "shiftScheduleCode": "DAY-08",
  "holidayName": null,
  "lateMinutes": 7,
  "earlyDepartureMinutes": null
}
```

A retry with the same kiosk and idempotency key and the same canonical request returns the original event response with `duplicate: true`. Reusing the key with a different challenge or assertion returns `409 Conflict`.

## Schedule-derived attendance outcomes

- The backend resolves the employee's effective shift at the server event instant using `Africa/Nairobi` business dates. Overnight check-ins are attributed to the shift start date, including after midnight.
- `scheduleStatus` is `SCHEDULED`, `HOLIDAY`, `NON_WORKING_DAY` or `UNASSIGNED`. Holidays and non-working days do not produce late/early metrics. Missing schedule history fails closed as `UNASSIGNED`; the backend does not infer a historical department from the employee's current department.
- `lateMinutes` is the whole-minute duration after the scheduled grace deadline. The grace period applies to check-in only; partial minutes are truncated down. A check-in at or before the grace deadline is on time.
- `earlyDepartureMinutes` is the whole-minute duration between check-out and scheduled end. There is no additional early-departure grace period; partial minutes are truncated down. A check-out at or after scheduled end is not early.
- Check-out uses the immutable schedule snapshot captured by the check-in event. Later schedule assignment changes do not rewrite an open session's original policy context.
- The append-only event stores its schedule snapshot and derived metric. `attendance_session_summary` exposes the paired check-in/check-out outcomes for reporting. Late arrivals and early departures enqueue HR alerts; no automatic disciplinary action is taken.
- Approved exception/correction records are not yet part of this API. Until issue #47 is implemented, no exception is inferred or silently applied; the raw schedule-based metric remains visible.

## Event and integrity rules

- Persist events append-only. Application roles must not update or delete historical attendance events.
- Each event records a generated event ID, employee ID, authenticated kiosk ID, action, server-assigned `TIMESTAMPTZ`, challenge ID, idempotency key, correlation ID and creation metadata. Do not persist raw recognition assertions if they contain unnecessary personal or biometric detail; retain only the minimum verification reference and approved outcome metadata.
- Enforce a unique constraint on the authenticated kiosk and idempotency key. Enforce one-time challenge consumption in the same transaction as event insertion.
- Serialize concurrent state transitions for the same employee (for example, lock the employee row) before checking the latest accepted event and appending a new one.
- Reject a second check-in while the employee has an open attendance session. Reject check-out when no open session exists. Do not silently convert one action into another.
- The backend verifies challenge and assertion expiry, kiosk/employee/action binding, one-time use, contract version and signature trust before accepting an event.
- A recognition timeout, unavailable model, invalid signature, failed verification or unapproved model must fail closed. No attendance event is written.
- Persist UTC instants. Convert to `Africa/Nairobi` only for business rules and presentation. Persist the resolved local `workDate` and schedule snapshot on each immutable event.
- Store no raw image, embedding, biometric template, recognition score or secret in attendance events or audit metadata.

## Error contract

| Status | Meaning |
|---|---|
| 400 | Malformed body, unsupported action or invalid identifier format |
| 401 | Missing/invalid kiosk authentication, expired timestamp or replayed nonce |
| 403 | Employee or kiosk is not authorized for the requested action |
| 404 | Opaque employee reference or challenge does not resolve |
| 409 | Duplicate state transition, consumed/mismatched challenge, or idempotency-key conflict |
| 422 | Recognition assertion is invalid, expired, untrusted or does not approve the challenge |
| 503 | Recognition dependency is unavailable; no attendance event is written |

Errors must be stable, bounded and free of biometric or credential material. Correlation IDs may be returned for support.

## Required verification

- PostgreSQL integration tests for migrations, append-only behavior, foreign keys, uniqueness and rollback.
- Schedule policy tests for grace boundaries, overnight shifts, holidays, non-working days, no assignment, schedule changes between sessions, and check-out using the check-in snapshot.
- Authentication tests for missing credentials, inactive/revoked kiosk, timestamp outside the allowed window and nonce replay.
- Challenge tests for signature verification, kiosk/employee/action binding, expiry and one-time use.
- Recognition assertion tests for trusted/untrusted signing keys, signature tampering, contract version, expiry, failure outcomes and key rotation.
- Idempotency tests for same-key/same-request retry, same-key/different-request conflict and concurrent duplicate requests.
- State tests for valid check-in/check-out, repeated check-in, check-out without an open session and concurrent requests for one employee.
- Authorization tests proving that a kiosk cannot choose another kiosk identity or submit an unsigned recognition decision.
- No real employee biometrics or live SMTP delivery in CI.

## Operational gate

The backend challenge and attendance-event endpoints are implemented, but they do not accept attendance until the backend challenge signing key, recognition verification key and explicit model-version allowlist are provisioned. Keep recognition disabled until the exact model, licence, privacy controls, liveness evidence and operational key distribution/rotation are approved. No secrets are committed. The recognition service must never receive attendance database credentials or write attendance records.

## Implemented signing profile

The backend uses compact JWS with Ed25519 signatures (`alg=EdDSA`, `typ=JWT`). The protected header contains exactly `alg`, `typ` and `kid`.

- Challenge JWS: signed by the backend with an Ed25519 PKCS#8 private key. Claims are `iss=faceattend-backend`, `aud=faceattend-recognition`, `sub` (employee UUID reference), `jti` (challenge UUID), `kiosk` (registered kiosk UUID), `action`, `iat`, `exp` and `ver=1`.
- Recognition assertion JWS: signed by the recognition service with its Ed25519 private key. The payload contains exactly the ten fields in the Recognition Outcome Contract. The backend pins one configured `kid` and public key, rejects other algorithms and unknown payload fields, and requires `MATCH`, `PASS` quality, `PASS` liveness, a valid UTC window of at most 60 seconds and an explicitly allowlisted model version.
- Key values are Base64-encoded DER. The backend challenge private key is configured only through `ATTENDANCE_CHALLENGE_PRIVATE_KEY`; the recognition verification public key is configured through `RECOGNITION_ASSERTION_PUBLIC_KEY`. Key IDs use `ATTENDANCE_CHALLENGE_KEY_ID` and `RECOGNITION_ASSERTION_KEY_ID`. Approved model versions are supplied as a comma-separated `RECOGNITION_ALLOWED_MODEL_VERSIONS` value.
- No private key or model allowlist is committed. If any required setting is absent, the endpoint fails closed with `503 Service Unavailable`. Recognition remains disabled until the model, licence, privacy controls and operational key distribution/rotation have been approved.
- The current implementation pins one active key ID per direction and does not support overlapping keys. Coordinate key rotation so the old key remains configured until all outstanding 30-second challenges and 60-second assertions have expired; then switch both services together.

The employee reference is the backend-generated employee UUID, not an employee number, name or email. The kiosk identity is always derived from the authenticated `KioskPrincipal`. The database stores only the SHA-256 hash of the compact recognition assertion, bounded outcome metadata and the model version; it never stores the assertion token or biometric payload.
