# Maintenance ticket management API

Super Admin and HR Manager users may create, list, update, start, resolve and close
maintenance tickets. Tickets preserve operational history and never use physical deletion.

## Lifecycle

`OPEN -> IN_PROGRESS -> RESOLVED -> CLOSED`

Only open tickets may be started. Only open or in-progress tickets may be resolved.
Only resolved tickets may be closed. Closed tickets cannot be updated.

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
