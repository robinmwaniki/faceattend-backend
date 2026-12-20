# Kiosk attendance event API contract (proposal)

**Status:** Proposed contract for issue #40; not an implemented or enabled API.

## Trust and authority

- The Java backend authenticates the registered kiosk using the existing kiosk credential, timestamp and one-time nonce filter.
- The backend derives the kiosk ID from the authenticated `KioskPrincipal`. A request body or query parameter must never select a kiosk identity.
- The backend resolves the opaque employee reference to an active employee and applies attendance-state and policy checks.
- The backend assigns the authoritative event timestamp using its UTC clock. Client timestamps are not accepted.
- Recognition is a backend-controlled dependency. The browser and kiosk must not submit `faceMatched`, a score, an embedding, a face image or a liveness boolean as authoritative evidence.
- The recognition service may return a bounded assertion to the backend for a backend-issued challenge. It must not write attendance records or possess attendance database credentials.

## Proposed flow

1. The authenticated kiosk requests an attendance challenge for an opaque employee reference and an allowed action.
2. The backend validates that the employee is active, creates a cryptographically unpredictable challenge ID, binds it to the authenticated kiosk, employee and action, and assigns a short expiry.
3. The backend invokes the configured recognition service using the challenge context. Recognition remains unavailable until the model, licence, privacy controls and liveness capability have been approved.
4. The backend records the challenge outcome internally. The kiosk cannot mark a challenge as verified.
5. The kiosk submits the attendance event request with the challenge ID and a client-generated idempotency key. The backend checks the challenge binding, expiry, one-time consumption, employee eligibility and current attendance state in one transaction.
6. The backend appends an immutable event and returns the original result for a safe retry using the same idempotency key.

## Proposed endpoints

All endpoints below require the existing registered-kiosk authentication headers.

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/kiosk/attendance-challenges` | Create a short-lived, kiosk-bound recognition challenge |
| POST | `/api/v1/kiosk/attendance-events` | Consume a verified challenge and append a check-in/out event |

### Create challenge request

```json
{
  "employeeReference": "opaque-employee-reference",
  "action": "CHECK_IN"
}
```

Allowed actions are `CHECK_IN` and `CHECK_OUT`. The employee reference is an opaque backend-issued identifier; the API must not accept names, email addresses or arbitrary employee IDs as identity proof.

### Create challenge response

```json
{
  "challengeId": "backend-issued-uuid",
  "expiresAt": "2026-12-20T14:00:30Z",
  "action": "CHECK_IN"
}
```

The challenge must be bound server-side to the authenticated kiosk, resolved employee, action and expiry. It is single-use. The challenge response is not itself proof of successful recognition.

### Append event request

```json
{
  "challengeId": "backend-issued-uuid",
  "idempotencyKey": "client-generated-uuid"
}
```

The kiosk does not supply `kioskId`, employee name, event timestamp, recognition score, match decision, liveness decision, image bytes or embedding. Those values are derived or verified by the backend.

### Append event response

```json
{
  "eventId": "backend-generated-uuid",
  "employeeReference": "opaque-employee-reference",
  "action": "CHECK_IN",
  "occurredAt": "2026-12-20T13:55:00Z",
  "kioskReference": "opaque-kiosk-reference",
  "correlationId": "request-correlation-id",
  "duplicate": false
}
```

A retry with the same kiosk and idempotency key and the same canonical request returns the original event response with `duplicate: true`. Reusing the key with a different challenge or action returns `409 Conflict`.

## Event and integrity rules

- Persist events append-only. Application roles must not update or delete historical attendance events.
- Each event records a generated event ID, employee ID, authenticated kiosk ID, action, server-assigned `TIMESTAMPTZ`, challenge ID, idempotency key, correlation ID and creation metadata.
- Enforce a unique constraint on the authenticated kiosk and idempotency key. Enforce one-time challenge consumption in the same transaction as event insertion.
- Serialize concurrent state transitions for the same employee (for example, lock the employee row) before checking the latest accepted event and appending a new one.
- Reject a second check-in while the employee has an open attendance session. Reject check-out when no open session exists. Do not silently convert one action into another.
- A challenge must be unexpired, unused, bound to the same kiosk and employee, and approved by the backend's recognition policy. A recognition timeout, unavailable model or failed verification must fail closed.
- Persist UTC instants. Convert to `Africa/Nairobi` only for business rules and presentation.
- Store no raw image, embedding, biometric template, recognition score or secret in attendance events or audit metadata.

## Error contract

| Status | Meaning |
|---|---|
| 400 | Malformed body, unsupported action or invalid identifier format |
| 401 | Missing/invalid kiosk authentication, expired timestamp or replayed nonce |
| 403 | Employee or kiosk is not authorized for the requested action |
| 404 | Opaque employee reference or challenge does not resolve |
| 409 | Duplicate state transition, consumed/mismatched challenge, or idempotency-key conflict |
| 422 | Recognition did not approve the challenge or the employee is ineligible |
| 503 | Recognition dependency is unavailable; no attendance event is written |

Errors must be stable, bounded and free of biometric or credential material. Correlation IDs may be returned for support.

## Required verification

- PostgreSQL integration tests for migrations, append-only behavior, foreign keys, uniqueness and rollback.
- Authentication tests for missing credentials, inactive/revoked kiosk, timestamp outside the allowed window and nonce replay.
- Challenge tests for kiosk/employee/action binding, expiry, one-time use and failed recognition.
- Idempotency tests for same-key/same-request retry, same-key/different-request conflict and concurrent duplicate requests.
- State tests for valid check-in/check-out, repeated check-in, check-out without an open session and concurrent requests for one employee.
- Authorization tests proving that a kiosk cannot choose another kiosk identity or submit a client-supplied recognition decision.
- No real employee biometrics or live SMTP delivery in CI.

## Implementation gate

This proposal does not create database tables, endpoints or recognition behavior. Before implementation, review the contract against the recognition service's versioned result schema and confirm the challenge lifecycle, challenge TTL and operational failure policy. The API must remain disabled until the backend event model and integration tests are complete.
