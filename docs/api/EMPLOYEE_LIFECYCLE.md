# Employee lifecycle API

All routes require an authenticated staff bearer session. Frontend role visibility is not an authorization boundary.

## Permissions
- SUPER_ADMIN and HR_MANAGER can administer employees across departments.
- DEPARTMENT_MANAGER is restricted to active departments with an explicit, active manager_scope grant. List requests must specify an authorized departmentId.
- EMPLOYEE cannot administer employee records.

## Routes
| Method | Route | Purpose |
|---|---|---|
| POST | /api/v1/employees | Create |
| GET | /api/v1/employees/{employeeId} | Read |
| GET | /api/v1/employees | Search and paginate |
| PUT | /api/v1/employees/{employeeId} | Update |
| PATCH | /api/v1/employees/{employeeId}/deactivate | Deactivate without deleting |
| PATCH | /api/v1/employees/{employeeId}/reactivate | Reactivate |

Create/update fields: employeeNumber, firstName, lastName, workEmail, phoneNumber, departmentId, optional userAccountId, optional hiredAt. Employee numbers are case-insensitively unique. A user account can be linked to one employee only. The account link is optional to support employee provisioning before login credentials.

List parameters: departmentId, search, page (zero-based, default 0), size (default 20, maximum 100), includeInactive (default false). The response includes totalElements and totalPages.

Duplicate employee numbers or linked accounts return 409. Missing employees return 404; invalid departments and pagination return 400; unauthorized access returns 403. Records are never hard-deleted. Effective create, update, deactivate and reactivate operations append a tamper-evident audit event in the same transaction.

Persisted timestamps are UTC instants. Business-time presentation uses Africa/Nairobi. Biometric templates, camera frames, passwords and session tokens are excluded from employee API responses.
