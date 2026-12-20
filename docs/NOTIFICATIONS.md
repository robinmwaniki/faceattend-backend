# FaceAttend email notifications

## Delivery model

FaceAttend uses SMTP only. Attendance requests do not wait for an email provider: the backend writes a notification intent to the PostgreSQL outbox in the same transaction as the attendance event, then a scheduled worker delivers it separately.

The outbox has four states:

- `PENDING`: waiting for delivery or a retry.
- `PROCESSING`: claimed by one worker using `FOR UPDATE SKIP LOCKED`.
- `SENT`: SMTP accepted the message.
- `FAILED`: a permanent error occurred or the retry limit was reached.

The default retry policy is five attempts with exponential backoff starting at 30 seconds and capped at one hour. A five-minute processing lease allows another worker to recover a message left in `PROCESSING` after a process crash. Error storage is limited to stable codes such as `SMTP_DELIVERY_FAILED`; exception messages, credentials and message bodies are not written to logs.

The unique key on attendance event, notification type and recipient prevents duplicate outbox rows. Concurrent workers cannot claim the same row. SMTP and PostgreSQL cannot participate in one atomic transaction, so delivery is **at least once**: if the SMTP server accepts a message but the process crashes before marking it `SENT`, the lease recovery may send it again. Do not treat this as an exactly-once email guarantee.

## Supported notifications

- Employee email for recorded check-in and check-out events.
- HR Manager and Super Admin alerts for late arrival or an attendance exception when an approved attendance-policy component explicitly requests one.

There is no hard-coded late-arrival threshold. The policy layer must define schedules, grace periods, holidays and employee exceptions before calling `enqueueLateArrivalAlert` with the controlled `LATE_ARRIVAL` reason code. HR exception messages use the controlled `ATTENDANCE_EXCEPTION` code; arbitrary free-form reasons are not copied into email payloads. The notification layer does not infer lateness from a clock time.

Recipients are resolved server-side from an employee's HR-managed work email, falling back to the linked active account email. HR alerts go only to active accounts with the `HR_MANAGER` or `SUPER_ADMIN` role. Kiosk and recognition requests cannot choose recipients.

## Email preferences

Authenticated users can read and update their own email preference:

- `GET /api/v1/me/notification-preferences/email`
- `PUT /api/v1/me/notification-preferences/email` with `{"enabled": false}` or `{"enabled": true}`

The default is enabled unless a preference row says otherwise. A linked employee's preference takes precedence over the account-level preference. Authenticated accounts without an employee link can still manage their account-level preference.

## SMTP configuration

SMTP is disabled by default. Enable it only after configuring deployment secrets:

| Environment variable | Gmail example / purpose |
|---|---|
| `SMTP_ENABLED` | `true` to start the delivery worker |
| `SMTP_HOST` | `smtp.gmail.com` |
| `SMTP_PORT` | `587` |
| `SMTP_USERNAME` | Dedicated sending Gmail account |
| `SMTP_PASSWORD` | Google App Password, not the normal account password |
| `SMTP_FROM` | Verified sender email address |
| `SMTP_STARTTLS_ENABLED` | `true` |
| `SMTP_STARTTLS_REQUIRED` | `true` |
| `SMTP_SSL_ENABLED` | `false` for Gmail submission on port 587 |
| `NOTIFICATION_POLL_INTERVAL_MS` | `30000` |
| `NOTIFICATION_BATCH_SIZE` | `20` |
| `NOTIFICATION_MAX_ATTEMPTS` | `5` |
| `NOTIFICATION_RETRY_BASE_SECONDS` | `30` |
| `NOTIFICATION_RETRY_MAX_SECONDS` | `3600` |
| `NOTIFICATION_PROCESSING_LEASE_SECONDS` | `300` |

Use the provider's app-password or SMTP credential flow. Store all credentials in Render or the deployment secret manager; never commit them to Git, frontend variables, tests, logs or documentation. The SMTP worker validates sender/recipient addresses, uses bounded connection/read/write timeouts and requires explicit TLS settings. Gmail's SMTP submission endpoint should use STARTTLS on port 587.

The SMTP configuration and scheduled worker are excluded from the `test` profile. Tests use a mocked `JavaMailSender`; no real messages are sent by CI.

## Data minimization

The outbox stores the recipient address and a minimal template payload (employee display name, event action, server timestamp and kiosk location). It does not store face images, embeddings, biometric templates, recognition assertions, match scores, liveness scores, credentials or tokens. Logs contain outbox IDs and stable error codes only.

Outbox rows are retained; no automatic deletion or destructive retention job is enabled. Define and approve a retention period before adding cleanup automation.
