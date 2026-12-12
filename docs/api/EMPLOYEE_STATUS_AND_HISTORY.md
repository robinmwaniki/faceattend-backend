# Employee status and employment history

## Status model

Employees have one of five employment statuses:

- `ACTIVE`: eligible for future attendance and biometric-enrollment workflows.
- `ON_LEAVE`: temporarily unavailable; not eligible for attendance or enrollment.
- `SUSPENDED`: access to attendance and enrollment is blocked pending review.
- `INACTIVE`: administratively deactivated; can be reactivated by HR.
- `TERMINATED`: employment ended; terminal and cannot be reactivated.

The existing `active` field remains as a compatibility flag and is true only when
`employmentStatus` is `ACTIVE`. `deactivatedAt` is null only for active employees.
Existing employee records are migrated to `ACTIVE` or `INACTIVE` based on their
previous lifecycle fields.

## API

All routes require an authenticated staff session.

### Change status

`PUT /api/v1/employees/{employeeId}/status`

Only Super Admin and HR Manager roles may change status.

Request:

```json
{
  "status": "ON_LEAVE",
  "reason": "Approved parental leave"
}
```

The server assigns `effectiveAt` using its UTC database clock. Clients cannot
backdate or future-date a status change. A nonblank reason (maximum 500 characters)
is required. The response is the updated employee representation, including
`employmentStatus`, `active`, and `deactivatedAt`.

### Read status history

`GET /api/v1/employees/{employeeId}/status-history`

Users may read history only when they are authorized to read the employee record.
Entries are ordered by effective time and include previous/new status, server
effective timestamp, reason and actor. The initial employee-creation status is
recorded. Existing employees receive a baseline history entry during migration;
its actor is null because the original actor is not available.

### Existing lifecycle routes

- `POST /api/v1/employees/{employeeId}/deactivate` changes `ACTIVE` to `INACTIVE`.
- `POST /api/v1/employees/{employeeId}/reactivate` changes `INACTIVE` to `ACTIVE`.

Both routes retain their existing response codes and write status-history and audit
records. They do not delete employee records or attendance history.

## Transition rules

- `ACTIVE` may transition to `ON_LEAVE`, `SUSPENDED`, `INACTIVE`, or `TERMINATED`.
- `ON_LEAVE` and `SUSPENDED` may transition to `ACTIVE`, each other, or `TERMINATED`.
- `INACTIVE` may transition to `ACTIVE` or `TERMINATED`.
- `TERMINATED` is terminal.
- Repeating the current status is rejected with HTTP 409.
- Transitions are serialized by locking the employee row. The status update, history
  row and tamper-evident audit event commit in one transaction.

## Attendance and enrollment eligibility

The employee service exposes `requireActiveEmployee(employeeId, operation)`.
Future biometric-enrollment and attendance command handlers must call this guard
before proceeding. It rejects any employee whose status is not `ACTIVE` with
HTTP 409 and does not create an attendance event. Those endpoints are not part of
F16 and must still be implemented with authenticated kiosk identity, liveness and
idempotency checks.

## Data retention

Status history is append-only at the application layer and references the employee
with `ON DELETE RESTRICT`; employee records are deactivated rather than deleted.
Timestamps are stored as `TIMESTAMPTZ` in UTC. The history records a reason and
actor for every post-migration transition.
