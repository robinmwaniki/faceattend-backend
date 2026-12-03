# Department management API

F15 adds department administration on top of the department records introduced by the identity schema. Departments are retained as historical references; the API intentionally does not expose physical deletion.

## Endpoints

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/departments` | Create a department |
| GET | `/api/v1/departments?page=0&size=50` | List departments with pagination |
| GET | `/api/v1/departments/{departmentId}` | Read one department |
| PUT | `/api/v1/departments/{departmentId}` | Replace department code and name |
| POST | `/api/v1/departments/{departmentId}/deactivate` | Deactivate a department |
| POST | `/api/v1/departments/{departmentId}/reactivate` | Reactivate a department |

There is no DELETE endpoint. Deactivation preserves department identity for employee, manager-scope and future attendance history.

## Authorization

- `SUPER_ADMIN` and `HR_MANAGER`: create, update, list, read, deactivate and reactivate departments.
- `DEPARTMENT_MANAGER`: list and read only departments with an active, explicitly granted `manager_scope`.
- `EMPLOYEE`: list and read only the department linked to their employee profile.
- Department Managers and Employees cannot administer departments.
- Authorization is enforced in the service layer; client-supplied roles or scope values are never trusted.

A department manager's list excludes inactive departments and revoked/future scopes. Employee department access is based on the authenticated account's employee link.

## Write request

```json
{
  "code": "OPS-01",
  "name": "Operations"
}
```

- Code is trimmed and uniqueness is case-insensitive using a database unique expression index on `upper(trim(code))`.
- Code is limited to 50 characters; name is limited to 150 characters.
- Code and name must be nonblank.
- Update replaces only code and name. It does not implicitly reactivate an inactive department.
- Create, update, deactivate and reactivate append tamper-evident audit events. Employee reassignment also appends `EMPLOYEE_DEPARTMENT_CHANGED` in addition to the normal employee update event.

## Deactivation and employee assignment

A department cannot be deactivated while it has active employees. HR must first transfer or deactivate those employee records. Deactivated employee records remain attached for history.

Department lifecycle changes lock the department row. Employee create/update validates and obtains a key-share lock on the destination department in the same transaction. This serializes department deactivation against new assignments so a concurrent request cannot assign an employee to a department after it has been deactivated.

Employee creation and reassignment continue to reject inactive departments. Department deactivation does not delete manager scopes; inactive departments are excluded from manager-scoped access, and reactivation makes still-valid scopes effective again.

## Pagination and failures

- `page` is zero-based; default 0.
- `size` defaults to 50 and is limited to 1–100.
- Optional `active=true|false` filters status.
- Results are ordered by normalized department code.
- Responses include `content`, `totalElements`, `page`, `size` and `totalPages`.

| Condition | HTTP result |
|---|---|
| Invalid/malformed write or pagination | 400 |
| Unauthenticated request | 401 |
| Caller lacks required role or department scope | 403 |
| Department does not exist | 404 |
| Duplicate department code (including case-only duplicate) | 409 |
| Department has active employees or repeated lifecycle transition | 409 |

Persisted timestamps are UTC instants. Business-time presentation remains the responsibility of clients using `Africa/Nairobi`.
