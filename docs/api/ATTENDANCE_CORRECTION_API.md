# Attendance correction and approval API

**Status:** Implemented as a separate, audited HR workflow. The original attendance events remain append-only; approved corrections update the effective session timestamps used by reporting.

## Authorization

All endpoints require an authenticated HR Manager or Super Admin. Employee and kiosk roles are denied. A requester cannot approve or reject their own request. The requester and reviewer are recorded as distinct user references.

## Endpoints

- `GET /api/v1/admin/attendance-sessions?fromDate=2026-12-01&toDate=2026-12-20&employeeReference={uuid}&status=CLOSED&page=0&size=25` — find sessions eligible for review. The date range is inclusive and limited to 367 days.
- `POST /api/v1/admin/attendance-corrections` — request a check-in or check-out timestamp correction.
- `GET /api/v1/admin/attendance-corrections?status=PENDING&page=0&size=25` — list correction requests, optionally filtered by status.
- `GET /api/v1/admin/attendance-corrections/{correctionId}` — retrieve the audit record.
- `POST /api/v1/admin/attendance-corrections/{correctionId}/approve` — approve a pending request.
- `POST /api/v1/admin/attendance-corrections/{correctionId}/reject` — reject a pending request.

Create request:

```json
{
  "sessionId": "attendance-session-uuid",
  "field": "CHECK_IN",
  "requestedAt": "2026-12-19T04:55:00Z",
  "reason": "Manager-confirmed transport disruption"
}
```

Review request:

```json
{
  "note": "Verified against the approved manager record"
}
```

## Business rules

- Timestamps are accepted and persisted as UTC instants. The service uses `Africa/Nairobi` to enforce the business-date boundary.
- A correction cannot move the original check-in or check-out event to a different Nairobi calendar date. This preserves the original shift/work-date snapshot; cross-date changes require a separately reviewed administrative process.
- A requested timestamp cannot be in the future or before the employee's hire date.
- Check-out corrections are allowed only for closed sessions. Check-in corrections can be requested for open or closed sessions.
- Check-out must not be earlier than the effective check-in. A correction cannot create an overlap with another session for the same employee.
- Only one pending correction may exist for a session field at a time. A later request can be made after the earlier request is approved or rejected.
- The request stores the before value, requested value, reason, requester and correlation ID. A reviewer must be a different HR user.
- Approval updates only the effective `attendance_session` timestamp. Rejection leaves the session unchanged. Both decisions record reviewer, decision time and optional note.
- The original `attendance_event` rows are never edited or deleted. Their original timestamps and raw schedule metrics remain available as evidence.
- `GET /api/v1/admin/attendance-sessions` reads `attendance_session_summary` and exposes original event timestamps, effective session timestamps, raw metrics, recalculated effective metrics and correction flags. HR reporting should use the effective metrics while retaining raw values for traceability.
- Every request, approval and rejection is written to the audit chain. Correction records cannot be deleted or edited after their one permitted transition from PENDING to APPROVED/REJECTED.
- Corrections do not automatically trigger disciplinary action. The workflow records the reviewed time adjustment; HR remains responsible for any separate employment decision.

## Failure behavior

- `400`: malformed request, future timestamp, hire-date violation, cross-business-date correction, or invalid time ordering.
- `401` / `403`: missing authentication or role not permitted; self-review is forbidden.
- `404`: session or correction does not exist.
- `409`: session changed, correction is no longer pending, a pending request already exists for the field, check-out is requested on an open session, or the corrected interval overlaps another session.
- Database writes, audit entries and effective session changes occur in one transaction. If any step fails, the whole decision rolls back.

## Verification

PostgreSQL integration coverage includes approval, rejection, self-review denial, role denial, immutable source events, effective report recalculation, cross-date/future rejection, open-session check-out rejection and concurrent duplicate requests. CI must execute these tests before the workflow is considered fully verified.
