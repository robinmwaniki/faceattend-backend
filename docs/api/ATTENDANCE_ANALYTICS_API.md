# Attendance analytics API

## Endpoint

`GET /api/v1/admin/attendance-analytics`

Requires an authenticated Super Admin or HR Manager. Department managers and employees are denied by the existing attendance-review authorization policy. The endpoint returns aggregate counts only; it does not expose employee names, employee numbers, or individual attendance records.

### Query parameters

| Parameter | Required | Description |
|---|---|---|
| `fromDate` | Yes | Inclusive business work date in ISO-8601 `YYYY-MM-DD` format. |
| `toDate` | Yes | Inclusive business work date in ISO-8601 `YYYY-MM-DD` format. |
| `period` | No | `DAILY`, `WEEKLY` or `MONTHLY`; defaults to `DAILY`. Weeks use PostgreSQL's Monday week boundary. |

The date range must be ordered and cannot exceed 367 inclusive calendar dates (366 days between the endpoints). Work dates are already assigned by the backend using `Africa/Nairobi`; aggregation does not reinterpret UTC instants using the database session timezone.

### Response

The response contains:
- `periods`: total, closed, open, late, early-departure and worked-second aggregates by period.
- `departments`: the same measures grouped by period and the employee's department effective on that work date.

Department assignment is resolved from `employee_department_history` as of each session's `work_date`, rather than the employee's current department. Sessions without a matching historical assignment are included under `Unassigned`; they are not silently dropped. A lateral single-row lookup prevents overlapping history rows from multiplying session counts.

Worked seconds include closed sessions only; open sessions contribute zero until a checkout closes the session. Late and early-departure counts include only sessions with a positive calculated value. These values are derived from `attendance_session_summary`, which is based on the immutable attendance event ledger and approved corrections.

### Example

```http
GET /api/v1/admin/attendance-analytics?fromDate=2026-12-01&toDate=2026-12-31&period=WEEKLY
Authorization: Bearer <HR-or-Super-Admin-session>
```

### Security and data boundaries

- The controller enforces `authorizationPolicy.canReviewAttendance`; backend authorization remains authoritative.
- No employee-level identifiers, names, contact details, biometric data, recognition scores or credentials are returned.
- Date filters and the period unit are bound query parameters. The period unit is selected from a closed enum, not arbitrary SQL input.
- Aggregate results are read-only and do not mutate attendance events, sessions, corrections or notification state.
- Reports and exports must use the same backend authorization and source-of-truth rules.

### Validation

Automated service tests cover required/ordered/bounded date ranges, supported period units and the aggregate response boundary. CI must pass before merge. Query plans and production-scale performance still require validation with representative PostgreSQL data before release.
