# Department management API

F15 adds non-destructive department administration. Department identifiers are case-insensitive and normalized by trimming whitespace and converting to uppercase.

## Endpoints

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/departments` | Create a department |
| GET | `/api/v1/departments?page=0&size=50` | List visible departments |
| GET | `/api/v1/departments/{departmentId}` | Read a department |
| PUT | `/api/v1/departments/{departmentId}` | Update code, name and description |
| POST | `/api/v1/departments/{departmentId}/deactivate` | Deactivate without deleting history |
| POST | `/api/v1/departments/{departmentId}/reactivate` | Reactivate |

## Authorization

- Super Admin and HR Manager: department administration and cross-department reads.
- Department Manager: read only explicitly assigned departments; inactive departments are excluded.
- Employee: no department administration or directory access.
- All authorization is enforced by backend service methods, not client-side controls.

## Rules and audit

- Department code is unique after trim + uppercase normalization.
- Department records are never physically deleted.
- Deactivation is rejected when repeated; employee records and historical references remain.
- Create, update, deactivate and reactivate actions append identifiers-only events to the tamper-evident audit chain in the same transaction.
- Employee department reassignment remains available through the employee update API and is recorded as a distinct audit event.
- Database timestamps are stored as UTC-capable `TIMESTAMPTZ` values.

## Pagination and errors

Page numbering starts at zero; page size defaults to 50 and is limited to 1–100. Invalid pagination or input returns 400, missing records return 404, unauthorized scope returns 403, duplicate codes and repeated state transitions return 409.
