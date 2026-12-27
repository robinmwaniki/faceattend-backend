# FaceAttend disaster recovery and operations runbook

## Status and assumptions

This is a provider-neutral recovery procedure. The repository does not identify a production database host, backup product, recovery region, RPO/RTO commitment, log-retention service or on-call roster. Those values must be approved and recorded by the service owner before this runbook is considered production-ready. Do not infer that a backup exists merely because a provider offers backups.

Recognition remains disabled pending separate model, privacy, security, licensing, bias and performance approval. Recovery must not enable inference or relax attendance authorization.

## Incident roles

| Role | Responsibility |
|---|---|
| Incident commander | Declare severity, coordinate responders, approve restore/rollback and record decisions. |
| Backend/database operator | Preserve evidence, assess API/database state, execute approved restore and verify schema/data. |
| Identity/security operator | Revoke compromised credentials, rotate signing/SMTP secrets and verify audit events. |
| HR operations owner | Approve employee-facing manual attendance fallback and reconcile approved records. |
| Kiosk fleet operator | Isolate, suspend/revoke and replace affected kiosk devices. |

Assign named people and a 24/7 escalation route in the deployment-specific operations record.

## Recovery objectives and backup controls

Before production approval, document:
- Database RPO and RTO, including whether point-in-time recovery is required.
- Backup frequency, encryption, retention, region/account separation and deletion policy.
- Backup failure alerts and the owner who acknowledges them.
- Recovery credentials stored in a secret manager with MFA and audited access.
- Restore-test schedule and evidence location.

Backups must include the PostgreSQL data required by the backend: attendance events/sessions, employee/department records, kiosk registrations/credential metadata, audit records, shift/holiday configuration and notification outbox state. Never export or back up raw camera frames, face images, embeddings or biometric templates through this application; no such recognition payload is required for attendance recovery.

## Database outage or corruption

1. Declare the incident and record UTC detection time, environment, latest release and database provider incident/reference.
2. Stop unsafe write traffic using the approved maintenance/traffic-control procedure. Do not delete, truncate or manually rewrite attendance data.
3. Confirm provider health, connection limits, storage capacity and recent migration history. Preserve database and application logs.
4. Select a backup/PITR point consistent with the approved RPO. Obtain incident-commander approval before restoring or promoting a recovery instance.
5. Restore into an isolated recovery database first. Verify schema migrations, row counts, foreign-key/integrity constraints and critical data relationships.
6. Validate attendance-event immutability, one-open-session invariants, kiosk status/credential references, audit trail continuity and notification outbox idempotency.
7. Reconcile the recovery point against external operational evidence. Do not replay attendance writes blindly; use idempotency keys and a reviewed reconciliation plan.
8. Switch traffic only after application smoke tests and HR/security sign-off. Keep the original source isolated until evidence preservation and rollback decisions are complete.

## Credential or signing-key compromise

1. Declare a security incident, preserve audit evidence and identify the affected key/credential class and exposure window.
2. Revoke the affected kiosk credential or user session. For a compromised kiosk, suspend/revoke the device before replacement.
3. Rotate affected JWT, attendance-challenge, recognition-verification and SMTP secrets through the secret manager and the approved key-rotation procedure. Never paste secret values into issues, logs or incident notes.
4. Verify the new key IDs and public-key configuration across services. Keep recognition disabled until signing/verification compatibility is proven.
5. Review audit events for unauthorized activity and assess whether attendance records require an approved correction workflow. Do not edit immutable events directly.
6. Record scope, rotation timestamps, affected key IDs (not key material), validation and follow-up actions.

## Kiosk replacement or compromise

1. Identify the kiosk using its server-side device ID and latest heartbeat.
2. Suspend it immediately if compromise is suspected; revoke it if the device or credential cannot be trusted.
3. Confirm the old credential is unusable and the old device cannot create challenges, heartbeats or attendance events.
4. Register a replacement device with a new identity and newly issued credential. Never copy or reuse the old secret.
5. Validate secure registration, heartbeat freshness and authorized kiosk check-in flow with a synthetic test account.
6. Record asset custody, operator, location, replacement ID and old credential revocation evidence.

## Network or power outage and manual attendance fallback

- Disable biometric attendance on kiosks that cannot establish a trusted backend connection. Do not accept offline client timestamps as authoritative attendance events.
- HR operations must use the organization-approved manual attendance fallback form/process. The organization must approve the form, identity verification, witnesses, privacy safeguards and retention before rollout.
- When service returns, HR reviews each fallback record and submits a reasoned correction through the auditable attendance-correction workflow. Do not bulk insert or silently backdate attendance events.
- Reconcile duplicates and conflicts against the authoritative event ledger; retain the approval and source evidence.
- Notify employees of the outage and fallback channel through an approved communication route.

## Recognition service outage

- Keep the recognition service disabled. Its liveness/readiness endpoints report process status and explicitly identify recognition as disabled pending model approval.
- Do not bypass recognition verification, sign attendance outcomes manually, or change the backend trust boundary to recover service.
- Use the approved manual attendance fallback until the service is restored and all separate model/privacy/security gates are met.

## SMTP outage

- Attendance events remain authoritative even when email delivery is unavailable.
- Preserve notification outbox records and retry metadata. Check SMTP provider availability, TLS, sender configuration and secret rotation without exposing credentials.
- Do not delete queued notifications or mark undelivered messages as sent to clear a backlog.
- After service restoration, verify idempotent delivery and terminal failure handling; report undelivered notifications to the responsible HR/security owner.

## Recovery validation and tabletop record

Use a non-production environment and synthetic data. Record the following for each exercise:

| Field | Required evidence |
|---|---|
| Exercise date/time | UTC start and end |
| Scenario | Database restore, credential compromise, kiosk replacement, network/power outage, recognition outage or SMTP outage |
| Participants | Named operator and approving owner |
| Recovery point | Backup/PITR identifier and age; never include secret material |
| Measured recovery | Actual elapsed time and data-loss window |
| Validation | Health checks, migration/integrity checks, authorization tests and HR reconciliation |
| Gaps | Failed steps, impact and remediation owner/date |
| Approval | Incident commander and service owner sign-off |

No production restore, backup verification or tabletop exercise is claimed by this documentation PR. Attach completed evidence before marking the disaster-recovery issue done.
