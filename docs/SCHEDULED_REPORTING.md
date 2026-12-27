# Scheduled attendance reporting foundation

This change introduces persistence primitives for recurring attendance reports and an idempotent delivery ledger.

## Current scope

- Schedule metadata supports daily, weekly and monthly recurrence.
- Schedules store their next due instant in UTC and explicitly pin presentation/scheduling to `Africa/Nairobi`.
- Weekly recurrence uses ISO weekday numbering (Monday = 1, Sunday = 7).
- Monthly recurrence is limited to days 1–28. This avoids silently shifting month-end schedules in shorter months.
- Each run is uniquely identified by schedule and reporting period, preventing duplicate period creation.
- Run states support pending, processing, sent, retry and terminal failure. Attempt count is database-bounded to five.
- Recipient lists are stored as JSON arrays with a maximum of twenty entries; application-level role and address validation is required before schedule creation.

## Deliberately not enabled yet

This migration does not create a scheduler, expose schedule-management endpoints, send report attachments, or activate SMTP. Those components must be added with authorization and integration tests before deployment. Existing PDF/XLSX generation remains the source of report bytes and its 5,000-session bound must remain in force.

## Security and operational requirements for the next implementation slice

- Only HR Manager and Super Admin actors with attendance-review permission may create, edit, pause or inspect schedules.
- Every recipient must be explicitly selected and validated; never infer recipients from all employees or accept arbitrary unverified external addresses.
- Re-check the actor's current authority when a schedule is changed; preserve actor IDs for audit.
- Claim due schedules and runs using PostgreSQL row locks with `SKIP LOCKED`; use bounded leases and retries.
- Generate each period from authoritative attendance-session APIs/services under a consistent read transaction.
- Send attachments through the existing SMTP configuration only when SMTP is explicitly enabled.
- Persist sanitized failure codes, never credentials, report contents or raw SMTP exception text.
- Keep schedule and run history; do not delete sent/failed records as a retry shortcut.
- Run database integration tests before enabling this workflow in any environment.
