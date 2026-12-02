# Tamper-evident audit logging

F13 introduces a general, append-only security audit trail with a SHA-256 hash chain.

## Recorded fields

Each event records a monotonically increasing sequence, event ID, optional actor account, event type, target type and ID, outcome, correlation ID, UTC timestamp, previous hash and event hash. Event types and outcomes are validated against strict, non-sensitive formats.

The actor is retained as a UUID snapshot without a cascading account foreign key, so account deactivation or retention cleanup cannot erase or block the historical audit trail. The audit event schema deliberately has no free-form request body, credential, image, biometric payload or arbitrary metadata field. Do not add secrets, passwords, bearer tokens, camera frames, embeddings or other sensitive payloads to audit events.

## Integrity model

- A singleton chain-head row serializes concurrent append operations using a PostgreSQL row lock.
- Every event hashes a length-prefixed canonical sequence of its fields, including the previous event hash.
- Event insert and chain-head advancement occur in the same database transaction.
- The database rejects UPDATE and DELETE against audit events with a trigger.
- The verifier checks sequence continuity, previous-hash links, every event hash and the stored chain head.
- The application exposes only read/list and integrity-verification operations; it has no update/delete API.

This detects accidental or unauthorized row alteration/deletion by ordinary application paths. A database superuser who can disable triggers and rewrite the entire chain can still tamper with it; production should periodically export/anchor the chain head to an independently controlled immutable store.

## Access and API

Only Super Admins can read or verify the audit log:

- `GET /api/v1/admin/audit-events?page=0&size=50`
- `GET /api/v1/admin/audit-events/integrity`

Page is zero-based and size is limited to 1–100. The API returns event metadata only and never exposes raw sensitive payloads.

## Correlation and time

The existing `X-Correlation-ID` filter places the server-generated ID in SLF4J MDC. Audit events capture that ID; internal events created outside an HTTP request receive a distinct `internal-<UUID>` correlation ID. Timestamps are persisted as UTC instants.

## Role changes

Role grants and revocations continue to write the F11 access-control audit record and now also append a chained `ROLE_GRANTED` or `ROLE_REVOKED` event to the general audit stream in the same transaction. A failure to append the chained event rolls back the role change.
