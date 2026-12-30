# FaceAttend user and operations guide index

This page is the entry point for administrators, HR reviewers, kiosk operators and technical support. It links to the current, role-specific procedures rather than duplicating API or recovery rules.

> **Operational status:** These documents describe implemented application behavior and required procedures. They do not certify that a production environment, SMTP provider, monitoring collector, backup schedule, on-call rota or physical kiosk has been provisioned or tested. Complete the owner sign-offs listed below before production use.

## Role-based guides

### Super Admin

- [Kiosk fleet administration](https://github.com/robinmwaniki/faceattend-frontend/blob/develop/docs/KIOSK_ADMINISTRATION.md) — register and manage kiosk lifecycle, status and heartbeat visibility.
- [Kiosk credential provisioning](https://github.com/robinmwaniki/faceattend-frontend/blob/develop/docs/KIOSK_CREDENTIAL_PROVISIONING.md) — issue, rotate and revoke device credentials; handle one-time secret display safely.
- [Kiosk registration API](../api/KIOSK_REGISTRATION.md) — backend registration and lifecycle contract.
- [Employee lifecycle API](../api/EMPLOYEE_LIFECYCLE.md) — employee records, account linking and non-destructive deactivation/reactivation.
- [Department management](../api/DEPARTMENT_MANAGEMENT.md) — department administration contract.

### HR Manager

- [Attendance review and correction workflow](https://github.com/robinmwaniki/faceattend-frontend/blob/develop/docs/ATTENDANCE_REVIEW.md) — review attendance sessions and submit/approve/reject corrections.
- [Attendance correction API](../api/ATTENDANCE_CORRECTION_API.md) — authorization, validation, audit and failure behavior.
- [Attendance analytics API](../api/ATTENDANCE_ANALYTICS_API.md) — aggregate reporting, date bounds and data semantics.
- [PDF attendance reports](../api/ATTENDANCE_PDF_REPORT.md) and [Excel attendance reports](../api/ATTENDANCE_EXCEL_REPORT.md) — export behavior and bounds.
- [Scheduled report management API](../api/SCHEDULED_REPORT_MANAGEMENT_API.md) and [scheduled reporting operations](../SCHEDULED_REPORTING.md) — create/deactivate schedules and understand worker/delivery controls.

### Kiosk operator / local support

- [Kiosk administration](https://github.com/robinmwaniki/faceattend-frontend/blob/develop/docs/KIOSK_ADMINISTRATION.md) and [credential provisioning](https://github.com/robinmwaniki/faceattend-frontend/blob/develop/docs/KIOSK_CREDENTIAL_PROVISIONING.md) — controlled setup and handover.
- [Camera lifecycle](https://github.com/robinmwaniki/faceattend-frontend/blob/develop/docs/KIOSK_CAMERA_LIFECYCLE.md) — permission, start/stop and resource cleanup behavior.
- [Kiosk heartbeat](../api/KIOSK_HEARTBEAT.md) — device authentication, freshness and failure semantics.
- [Disaster recovery runbook](DISASTER_RECOVERY.md) — device replacement, network/power outage and manual fallback.

### Technical support / platform operator

- [Local development](../development/LOCAL_DEVELOPMENT.md) — supported local startup, database and health checks.
- [Monitoring and alerting](MONITORING_AND_ALERTING.md) — health metrics, Prometheus scrape endpoint, proposed alerts and deployment work still required.
- [Structured observability](STRUCTURED_OBSERVABILITY.md) — correlation IDs, log fields and sensitive-data exclusions.
- [Disaster recovery](DISASTER_RECOVERY.md) — incident roles, recovery sequence and evidence template.
- [Dependency security](../DEPENDENCY_SECURITY.md) — vulnerability triage and exception process.
- [Privacy request handling](PRIVACY_REQUEST_HANDLING.md) — intake, verification, restricted record search, escalation and closure checklist; requires privacy-owner and legal review before operational use.
- [Notifications](../NOTIFICATIONS.md) — SMTP outbox behavior and safe troubleshooting.
- [Integration guide](../api/INTEGRATION_GUIDE.md) — service trust boundaries, authentication and retry contracts.

## Common operating procedures

### 1. Employee lifecycle

1. An authorized HR Manager or Super Admin creates the employee record and assigns an active department.
2. Link a user account only when the account exists and is eligible; the employee record does not require a login.
3. Update profile fields through the employee workflow. Do not create a second employee record to correct a profile.
4. Deactivate a departing/ineligible employee through the lifecycle action; do not delete the record because attendance history references it.
5. Reactivation is an explicit authorized action. Confirm the employment decision outside the application before changing status.

The backend enforces role and department scope. A client-side hidden button is not an authorization control.

### 2. Attendance exception review

1. HR filters sessions using the business date and available employee/status filters.
2. Compare the session with the employee's supporting evidence and applicable company policy.
3. Submit a correction request with a clear reason; do not directly edit attendance events.
4. A different authorized HR Manager or Super Admin reviews the request. Self-approval is rejected.
5. Record the decision and any review note. The backend retains original immutable events and the audit history.

**Important:** open sessions are not automatically clocked out. Break deduction, missing-clock-out thresholds and automatic closure are not enabled because the required business policy has not been approved. Use the organization's approved manual exception process and the audited correction workflow.

### 3. Kiosk credential handling

1. Verify physical device identity and authorized location before registration.
2. Issue a credential only through the protected Super Admin workflow.
3. Store the one-time secret directly in the approved device secret store; never paste it into chat, email, screenshots, tickets or source control.
4. Verify authenticated session and heartbeat before handover.
5. If a secret is lost or exposed, rotate/revoke it. Never attempt to recover the original secret from metadata.
6. Suspend/revoke a compromised kiosk before replacement. Do not reuse its credential.

The kiosk UI foundations do not by themselves prove that a physical kiosk has passed acceptance testing.

### 4. Service and email incidents

1. Check application health/readiness and the deployment's approved monitoring dashboard.
2. Capture the UTC incident time, environment, correlation ID and sanitized error context.
3. For SMTP failure, preserve queued outbox work; do not mark unsent messages as delivered or delete the queue to clear alerts.
4. For database or service outage, follow the recovery runbook and use the approved manual attendance fallback.
5. Reconcile fallback records through HR review and the correction workflow; never insert backdated attendance events directly.

### 5. Scheduled reports

- Schedule management is restricted to HR Manager and Super Admin.
- Recipients must be active HR Manager or Super Admin account email addresses.
- Schedules use `Africa/Nairobi` business time; stored instants use PostgreSQL timestamp-with-time-zone.
- Delivery requires both `SCHEDULED_REPORTING_ENABLED=true` and `SMTP_ENABLED=true`. Both remain disabled by default.
- Enabling delivery requires deployment-owner approval, SMTP secret provisioning, monitoring, retention and a controlled delivery test. No production values are supplied by this repository.

## Production readiness record — owner sign-off required

The following are deployment and stakeholder responsibilities, not tasks that documentation can complete:

| Control | Evidence required before production |
|---|---|
| Identity and roles | Named Super Admin/HR owners, account lifecycle and access review |
| Employee and attendance policy | Approved break, missing-clock-out, correction and manual-fallback rules |
| Kiosk fleet | Physical inventory, location, credential custody, supported browser/device matrix and recorded device tests |
| SMTP | Approved provider, sender identity, secret storage, delivery test, retry/alert owner and retention |
| Scheduled reports | Approved recipients, report scope, delivery enablement approval and audit/retention review |
| Database backup | Provider, encryption, access controls, frequency, retention, backup-failure alert and owner |
| Restore readiness | Isolated restore evidence, measured RPO/RTO and approved recovery runbook |
| Monitoring | External collector, least-privilege scrape identity, alert routing, paging and named on-call owner |
| Security | Independent penetration-test scope/results and reviewed live Dependabot/code-scanning findings |
| Privacy and biometrics | Qualified Kenyan privacy/legal review, DPIA decision, lawful basis, notice, alternatives and retention/deletion approval |
| Pilot | Synthetic acceptance evidence, approved cohort, go/no-go criteria, manual fallback and company sign-off |

Do not treat an unfilled row as implicitly approved. Record the decision, owner, date and evidence link in the relevant issue before closing it.

## Safety boundaries

- The backend remains authoritative for employee eligibility, kiosk identity, attendance state, timestamps and audit records.
- Recognition remains disabled pending model licence/provenance, privacy, security, representative evaluation and stakeholder approval.
- Do not collect, store or log raw face images, embeddings, biometric templates, recognition scores or device secrets in support workflows.
- Do not bypass signature verification, device authorization, audit controls or manual fallback approvals during an incident.
- All business-date examples and UI presentation use `Africa/Nairobi`; persisted event timestamps are UTC instants.
