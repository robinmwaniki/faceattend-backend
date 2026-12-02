# Role-based access control

F11 adds backend-enforced authorization. Frontend visibility is never an authorization boundary.

## System roles and policy

| Role | Access policy |
|---|---|
| `SUPER_ADMIN` | Full administrative access, including role administration |
| `HR_MANAGER` | Employee and attendance administration; access across departments |
| `DEPARTMENT_MANAGER` | Department data only when an active `manager_scope` grant exists |
| `EMPLOYEE` | Own account only; no administrative operations |

The policy component exposes reusable checks for access-control administration, employee administration, kiosk administration (Super Admin only), attendance review, department scope and own-account access. Business controllers/services must use these checks with Spring method security, for example:

```java
@PreAuthorize("@authorizationPolicy.canAccessDepartment(authentication, #departmentId)")
public DepartmentReport getReport(UUID departmentId) { ... }
```

For employee self-service, use `canAccessOwnAccount(authentication, #accountId)`. Do not accept role codes, user IDs or department scope from request bodies as proof of authorization.

## Role administration

- Only `SUPER_ADMIN` may grant or revoke a system role.
- Role codes are allowlisted and resolved against the seeded role table.
- Repeated grants/revocations are idempotent and do not create duplicate audit events.
- Every effective change writes an `access_control_audit` row in the same transaction.
- The last active Super Admin cannot have that role revoked. A transaction-scoped PostgreSQL advisory lock serializes this invariant.
- Account/role changes are not exposed as public registration.

Endpoints:

- `POST /api/v1/admin/users/{userId}/roles/{roleCode}` — grant role.
- `DELETE /api/v1/admin/users/{userId}/roles/{roleCode}` — revoke role.

Both return `204 No Content`; unknown roles return `400`, missing accounts return `404`, and attempts to remove the last active Super Admin return `409`.

## Department isolation

Department Managers are authorized only when an unrevoked `manager_scope` row exists for their authenticated account and the requested active department. Missing, revoked, future-dated or inactive-department grants fail closed. Super Admins and HR Managers can access all departments.

## Audit and operations

The audit table records actor, target, action, role code and database-generated UTC timestamp. Audit rows are append-only at the application boundary; no update/delete endpoint is provided. Database permissions for the runtime role should also deny update/delete on this table in production.

The backend must continue to use authenticated database-resolved authorities. Client-supplied role claims are not accepted. Kiosk/device authentication is a separate identity domain and must not reuse staff roles or bearer tokens.
