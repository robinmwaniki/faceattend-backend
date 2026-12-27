# Maintenance ticket management API

Super Admin and HR Manager users may create, list, update, start, resolve and close
maintenance tickets. Tickets preserve operational history and never use physical deletion.
Employee-role accounts cannot access this administrative API.

## Operational ownership

- **Ticket owner:** the HR Manager or Super Admin who assigns and tracks the work.
- **Technical assignee:** an active user account selected for the maintenance task.
- **Kiosk reference:** an optional registered kiosk identifier. A ticket does not grant
  kiosk access or change the kiosk's lifecycle state.
- **Escalation:** unresolved critical-priority tickets should be escalated through the
  organization's existing operational incident process; this API does not send alerts.

## Lifecycle

`OPEN -> IN_PROGRESS -> RESOLVED -> CLOSED`

Only open tickets may be started. Only open or in-progress tickets may be resolved.
Only resolved tickets may be closed. Closed tickets cannot be updated. Each successful
create, update, start, resolve and close operation writes an audit event. The actor,
action, target and outcome are recorded; credentials, biometric material and ticket
secrets must not be added to audit metadata.

## Access control

Every endpoint requires an authenticated account with the Super Admin or HR Manager
maintenance permission. Authentication alone is insufficient. Authorization is enforced
by the backend service for list, read, create, update and lifecycle operations. An
employee-role request is rejected with `403`; an unauthenticated request is rejected
with `401`.

## Endpoints

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/admin/maintenance-tickets` | Create a ticket |
| GET | `/api/v1/admin/maintenance-tickets?page=0&size=50` | List and filter tickets |
| GET | `/api/v1/admin/maintenance-tickets/{ticketId}` | Read a ticket |
| PUT | `/api/v1/admin/maintenance-tickets/{ticketId}` | Update ticket details |
| POST | `/api/v1/admin/maintenance-tickets/{ticketId}/start` | Start work |
| POST | `/api/v1/admin/maintenance-tickets/{ticketId}/resolve` | Resolve a ticket |
| POST | `/api/v1/admin/maintenance-tickets/{ticketId}/close` | Close a resolved ticket |

Tickets may reference a registered kiosk and an active user assignee. Unknown
kiosk or assignee IDs fail with `404`. Invalid transitions fail with `409`.
Page size is limited to 100; page and size outside their supported ranges fail with
`400`. Results can be filtered by status, priority and kiosk ID.

## Failure handling and recovery

- **401:** authenticate again; do not retry the request with a stale token.
- **403:** confirm the operator's assigned role and maintenance permission. Do not
  work around the denial by using a more privileged service account.
- **404:** verify the ticket, kiosk or active assignee identifier before retrying.
- **409:** read the current ticket state and follow the allowed lifecycle transition.
  Do not retry a rejected transition blindly.
- **5xx / database outage:** preserve the ticket reference and retry only after the
  service and database recover. The service uses a transaction for ticket changes and
  their audit event; a failed transaction must not be treated as a completed change.

Tickets are not physically deleted. If a ticket is no longer actionable, move it through
the permitted lifecycle rather than editing database rows directly. Database restoration
must follow the platform backup/restore runbook; verify the audit-chain integrity after
restoration before resuming operational use.

## Monitoring and privacy

Monitor API error rates, database availability, and audit-chain integrity using the
platform's existing health and audit controls. Alerting thresholds and on-call routing
are deployment-specific and must be configured by the operator before production use.
Do not log access tokens, passwords, face images, biometric templates, embeddings,
recognition assertions or other biometric payloads. Ticket descriptions should contain
only operational details needed to repair the system.

## Verification evidence

The integration suite uses an isolated PostgreSQL Testcontainer and covers the ticket
lifecycle, invalid transitions and input, filtered listing, unauthenticated access,
employee-role denial, and audit-event creation. These tests are automated evidence only;
they are not a substitute for a production operational drill, monitoring configuration,
or independent security review.
