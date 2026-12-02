# Employee lifecycle API

F14 introduces the workforce employee record independently from staff login identity. An employee may exist without a login account; when linked, the relationship is optional and one-to-one.

## Endpoints

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/employees` | Create employee |
| GET | `/api/v1/employees?page=0&size=50` | List employees with pagination |
| GET | `/api/v1/employees/{employeeId}` | Read one employee |
| PUT | `/api/v1/employees/{employeeId}` | Update employee details |
| POST | `/api/v1/employees/{employeeId}/deactivate` | Deactivate and retain the record |
| POST | `/api/v1/employees/{employeeId}/reactivate` | Reactivate a retained record |

There is deliberately no DELETE endpoint. Employee records can be referenced by future enrollment and attendance history, so lifecycle changes are non-destructive.

## Authorization

- `SUPER_ADMIN` and `HR_MANAGER`: create, update, list and read across departments; deactivate/reactivate.
- `DEPARTMENT_MANAGER`: read/list employees only within currently active, explicitly granted `manager_scope` departments.
- `EMPLOYEE`: read only the employee profile linked to their authenticated account; list results are restricted to that profile.
- No client-supplied role, department scope or account ID is treated as proof of authorization.

Department-scoped reads fail closed when the manager scope is missing, revoked, future-dated or the department is inactive. A department filter outside the caller's scope returns `403`.

## Create/update request

```json
{
  "employeeNumber": "EMP-0042",
  "firstName": "Amina",
  "lastName": "Njeri",
  "workEmail": "amina@example.invalid",
  "phone": "+254700000000",
  "departmentId": "00000000-0000-0000-0000-000000000000",
  "userAccountId": null,
  "hireDate": "2024-01-15"
}
```

- Employee number is trimmed, normalized to uppercase and unique case-insensitively.
- First and last names are required; work email and phone are optional.
- Department must exist and be active.
- User account link is optional, one-to-one, and may reference only an ACTIVE or PENDING account.
- Hire date is a local calendar date; persisted event timestamps use UTC instants.
- Update uses full-replacement semantics for the writable profile fields. Omitted optional fields become null; active/deactivated state is changed only through lifecycle endpoints.

## Pagination and response

- `page` is zero-based; default 0.
- `size` defaults to 50 and is limited to 1–100.
- The response contains `content`, `totalElements`, `page`, `size` and `totalPages`.
- Results are ordered by normalized employee number.
- Department Managers receive only records from granted departments; Employees receive only their linked record.

## Lifecycle and audit

Deactivation sets `active=false` and records `deactivated_at`; reactivation sets `active=true` and clears `deactivated_at`. Repeating the current state transition returns `409 Conflict`. Employee rows are never physically deleted by this API.

Create, update, deactivate and reactivate actions append `EMPLOYEE_CREATED`, `EMPLOYEE_UPDATED`, `EMPLOYEE_DEACTIVATED` and `EMPLOYEE_REACTIVATED` events to the F13 audit hash chain in the same transaction as the write. Audit events contain identifiers and action metadata only, not employee request bodies or secrets.

## Failure behavior

| Condition | HTTP result |
|---|---|
| Invalid or malformed request | 400 |
| Unauthenticated request | 401 |
| Authenticated caller lacks role/scope | 403 |
| Employee or department does not exist | 404 for HR/Super Admin and department filters; out-of-scope employee IDs are intentionally hidden behind 403 |
| Duplicate employee number or account link | 409 |
| Inactive department or repeated lifecycle transition | 409 |

F16 will extend this basic active/deactivated lifecycle with effective-dated employment-status history and attendance/enrollment eligibility rules. F15 will add department administration; F14 uses the department records established by the identity schema.
