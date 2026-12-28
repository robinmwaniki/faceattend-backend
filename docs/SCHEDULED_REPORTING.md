# Scheduled attendance reporting

## Implemented workflow

- HR Manager and Super Admin users can create, list and deactivate daily, weekly and monthly schedules.
- Schedule occurrences are materialized into an idempotent run ledger using the schedule and reporting-period unique key.
- Queue workers claim due schedules and report runs in bounded batches with PostgreSQL row locking and `SKIP LOCKED`.
- Run claims use leases. Expired leases can be recovered, stale workers are fenced from changing run state by the run attempt number, and retry attempts are capped at five.
- PDF and XLSX attachments are generated through the existing attendance report services, preserving their authoritative query path and 5,000-session limit.
- Delivery recipients are revalidated at send time and must still be active HR Manager or Super Admin accounts. Recipient addresses are sent as BCC with an undisclosed-recipient To header, avoiding extra delivery to the sender mailbox and disclosure of the recipient list.
- SMTP authentication failures and invalid recipients are terminal; transient delivery failures use bounded exponential backoff. Failure codes and details are sanitized.
- All schedule times and report presentation use `Africa/Nairobi`; persisted instants remain UTC.

## Activation controls

All scheduled reporting is disabled by default.

Set `SCHEDULED_REPORTING_ENABLED=true` to activate the schedule materializer and report-run worker. Report email delivery additionally requires `SMTP_ENABLED=true` and the existing SMTP host, credentials, sender and TLS settings to be valid.

The scheduled report controls are:

| Environment variable | Default | Purpose |
| --- | --- | --- |
| `SCHEDULED_REPORTING_ENABLED` | `false` | Enables scheduled reporting workers |
| `SCHEDULED_REPORT_POLL_INTERVAL_MS` | `30000` | Worker polling interval |
| `SCHEDULED_REPORT_BATCH_SIZE` | `10` | Maximum claimed items per poll |
| `SCHEDULED_REPORT_MAX_ATTEMPTS` | `5` | Maximum delivery attempts (database capped) |
| `SCHEDULED_REPORT_RETRY_BASE_SECONDS` | `60` | Exponential retry base |
| `SCHEDULED_REPORT_RETRY_MAX_SECONDS` | `3600` | Maximum retry delay |
| `SCHEDULED_REPORT_PROCESSING_LEASE_SECONDS` | `900` | Run claim lease |

## Delivery semantics and operations

- The run ledger is durable and idempotent per schedule/reporting period.
- PostgreSQL leases and attempt fencing prevent an expired worker from changing the state owned by a newer attempt.
- SMTP delivery is at-least-once: if an SMTP server accepts a message but the process loses its lease or crashes before recording `SENT`, a later retry can send a duplicate. SMTP does not provide a transaction with the database. Operators should use the run ID when investigating delivery.
- Do not enable SMTP or scheduled reporting in production until provider credentials, recipient governance, monitoring, retention and operational ownership are approved.
- The workers do not perform biometric inference or include biometric data in reports.
- Database-backed tests cover claim, lease recovery, stale-attempt fencing, retry limits and terminal failure. Worker tests cover report format, attachment, recipient authorization and SMTP failure handling.
