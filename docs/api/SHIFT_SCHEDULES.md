# Shift schedules, assignments and company holidays

## Business rules

- The business calendar is fixed to `Africa/Nairobi`. Schedule times are local wall-clock times in that zone; persisted event timestamps remain UTC instants.
- A schedule requires an explicit start time, end time, grace period and non-empty set of ISO weekdays (1=Monday through 7=Sunday). There is no implicit default schedule or default work week. The grace period must be non-negative and cannot exceed the scheduled shift duration.
- If end time is earlier than start time, the shift is overnight and ends on the following local calendar date. Equal start/end times are rejected; 24-hour shifts are not supported.
- The shift work date is the local date on which the shift starts. Grace deadline is the scheduled start instant plus the configured grace period.
- Effective dates on assignments are inclusive. A null `effectiveTo` means no planned end date.
- An employee-specific assignment takes precedence over a department assignment for the same work date. Department assignments apply only when no employee-specific assignment is effective.
- Two assignments for the same employee cannot overlap; two assignments for the same department cannot overlap. The service locks the target employee/department row before checking the date range so concurrent writes cannot create overlapping assignments.
- A schedule definition becomes immutable once any assignment references it. Create a new schedule code for changed shift times, days or grace periods; this preserves historical interpretation.
- Current/future assignments must be closed before a schedule can be deactivated. Closing an assignment is append-preserving: the endpoint sets an inclusive end date and does not delete the record.
- A company-wide holiday has no department ID. A department holiday applies only to that department. If both exist, the department-specific holiday name is returned; either holiday suppresses the scheduled shift.
- Past holiday records and past assignment dates cannot be rewritten through these APIs. This prevents historical attendance interpretation from silently changing.
- No assignment means no scheduled shift. A holiday or non-working day is not late. Late-arrival/early-departure calculations are a separate attendance-policy feature and must consume the resolver output; this module does not silently mark attendance events.

## Schedule API

All endpoints require an authenticated HR Manager or Super Admin. Authorization is enforced in the backend service, not by frontend navigation.

- `GET /api/v1/admin/shift-schedules?page=0&size=50&active=true` — paginated schedules.
- `POST /api/v1/admin/shift-schedules` — create a schedule.
- `GET /api/v1/admin/shift-schedules/{scheduleId}` — read a schedule.
- `PUT /api/v1/admin/shift-schedules/{scheduleId}` — update only before the schedule has any assignments.
- `POST /api/v1/admin/shift-schedules/{scheduleId}/deactivate` and `/reactivate`.
- `GET /api/v1/admin/shift-schedules/assignments?employeeId=...` or `?departmentId=...` — list assignments.
- `POST /api/v1/admin/shift-schedules/assignments` — create an employee- or department-level effective-dated assignment. Exactly one target ID is required.
- `POST /api/v1/admin/shift-schedules/assignments/{assignmentId}/close` — set the inclusive `effectiveTo` date; the record is retained.
- `GET /api/v1/admin/shift-schedules/resolve?employeeId=...&workDate=YYYY-MM-DD` — resolve the schedule for a shift start date.
- `GET /api/v1/admin/shift-schedules/resolve-at?employeeId=...&at=...` — resolve the active shift for an instant, including an overnight shift that started on the previous local date.

Example schedule request:

```json
{
  "code": "WEEKDAY_DAY",
  "name": "Weekday day shift",
  "startTime": "08:00:00",
  "endTime": "17:00:00",
  "gracePeriodMinutes": 10,
  "workingDays": [1, 2, 3, 4, 5]
}
```

Example assignment request:

```json
{
  "shiftScheduleId": "8b21d0f3-0c3e-4c35-a6b9-8a5d9a10d85d",
  "employeeId": "4b2f59e6-83bd-4a65-b7d4-27f7c83b78b4",
  "effectiveFrom": "2027-01-01",
  "effectiveTo": null
}
```

## Holiday API

- `GET /api/v1/admin/company-holidays?fromDate=YYYY-MM-DD&toDate=YYYY-MM-DD&departmentId=...` — list holidays in a maximum 366-day range; omit department ID to list all scopes.
- `POST /api/v1/admin/company-holidays` — create a company-wide or department-specific holiday.
- `PUT /api/v1/admin/company-holidays/{holidayId}` — update a future holiday.
- `POST /api/v1/admin/company-holidays/{holidayId}/deactivate` and `/reactivate`.

Example company-wide holiday request:

```json
{
  "holidayDate": "2027-01-01",
  "name": "New Year's Day",
  "departmentId": null
}
```

## Resolution behavior

The resolver returns:

- `holiday=true` and the applicable holiday name when a company or department holiday exists.
- `hasAssignment=false` and `scheduled=false` when no effective assignment exists.
- `hasAssignment=true`, `workingDay=false`, `scheduled=false` when an assignment exists but the date is not in its working days.
- `scheduled=true` with local start/end times and UTC `startAt`, `endAt` and `graceDeadline` instants when the employee is expected to work.
- `overnight=true` when the end time falls on the next local date.

The `resolve-at` operation checks the previous local work date first, so a currently active overnight shift is not incorrectly attributed to the next day's schedule.

## Failure behavior

- 400: invalid time range, duplicate weekday, invalid assignment target/date range, invalid pagination or holiday range.
- 401/403: missing authentication or caller lacks HR/Super Admin authority.
- 404: referenced schedule, employee, department, assignment or holiday does not exist.
- 409: duplicate schedule/holiday, overlapping assignment, inactive target, assigned schedule mutation, schedule deactivation with active/future assignments, or attempted historical rewrite.
- Database and audit failures roll back the transaction; a schedule/assignment/holiday write is not reported as successful if its audit record fails.

## Data and migration

Liquibase migration `016-shift-schedules.xml` creates `employee_department_history`, `shift_schedule`, `shift_schedule_assignment` and `company_holiday`. Schedule assignment overlap is guarded by a target-row lock plus a transactional overlap check. Holiday uniqueness is also enforced by PostgreSQL partial unique indexes. No schedule is seeded automatically; HR must create and assign explicit policy.
