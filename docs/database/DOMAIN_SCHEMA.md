# FaceAttend — PostgreSQL Domain Schema and Data Ownership

**Status:** F08 design proposal — for technical, security and stakeholder review  
**Scope:** One company, one physical location, 500+ employees, multiple registered kiosks  
**Database:** PostgreSQL 17; Liquibase is the sole schema migration manager  
**Timezone:** Persist absolute instants as `TIMESTAMPTZ` (UTC); use `Africa/Nairobi` at business-rule and presentation boundaries

> This document is a logical and physical-design baseline, not a production migration or approval to collect biometric data. Domain tables are introduced in later issue-scoped changes after the relevant access, privacy, retention and operational controls are reviewed.

## 1. Design decisions

1. PostgreSQL is the authoritative system of record. The backend owns all writes to business data.
2. The deployment is intentionally single-company and single-location. Do not add speculative tenant or multi-site partitioning. A `company_profile` and `site_location` record hold the configured organization and site context.
3. Use UUID primary keys, foreign keys, explicit unique/check constraints and named indexes.
4. Keep staff login identity separate from the employee record. A system administrator may exist without an employee profile; an employee account is optional and one-to-one.
5. Keep biometric material in a separate PostgreSQL schema, `biometrics`, with stricter database grants and application access paths than ordinary HR data.
6. Never store raw camera frames or raw face images in the default schema. Encrypted biometric templates are still sensitive biometric data and require approved lawful basis, DPIA, retention, deletion and access controls before enrollment.
7. Attendance events and audit events are append-only. Corrections are separate records; never overwrite the original event.
8. Use UTC instants for recorded events. Store local shift concepts as local date/time plus an explicit IANA timezone where needed.
9. The database enforces uniqueness and referential integrity; application checks alone are insufficient.
10. Use Liquibase changesets with author exactly `robin`. The schema design itself adds no migration or live employee data.

## 2. Logical entity relationship diagram

The diagram shows principal relationships, not every audit or lookup foreign key. Optional relationships are marked in the data dictionary.

```mermaid
erDiagram
    COMPANY_PROFILE ||--|| SITE_LOCATION : configures
    DEPARTMENT ||--o{ EMPLOYEE : contains
    EMPLOYEE o|--o| USER_ACCOUNT : may_have
    USER_ACCOUNT ||--o{ USER_ROLE : assigned
    ROLE ||--o{ USER_ROLE : grants
    DEPARTMENT ||--o{ MANAGER_SCOPE : scopes
    USER_ACCOUNT ||--o{ MANAGER_SCOPE : receives
    SITE_LOCATION ||--o{ KIOSK_DEVICE : hosts
    KIOSK_DEVICE ||--o{ KIOSK_CREDENTIAL : authenticates
    EMPLOYEE ||--o{ BIOMETRIC_ENROLLMENT : enrolls
    BIOMETRIC_ENROLLMENT ||--o{ FACE_TEMPLATE : creates
    EMPLOYEE ||--o{ SHIFT_ASSIGNMENT : receives
    SHIFT ||--o{ SHIFT_ASSIGNMENT : assigned
    KIOSK_DEVICE ||--o{ ATTENDANCE_EVENT : originates
    EMPLOYEE ||--o{ ATTENDANCE_EVENT : records
    ATTENDANCE_EVENT ||--o{ ATTENDANCE_CORRECTION : corrected_by
    EMPLOYEE ||--o{ LEAVE_REQUEST : requests
    USER_ACCOUNT ||--o{ NOTIFICATION : receives
    USER_ACCOUNT ||--o{ AUDIT_EVENT : acts
    KIOSK_DEVICE o|--o{ AUDIT_EVENT : subject
```

## 3. Schema and ownership boundaries

| Schema / module | Owner | Purpose | Access boundary |
|---|---|---|---|
| `public` platform | Platform | Company/site configuration and shared metadata | Backend platform module |
| `public` identity | Identity module | User accounts, roles, role assignments and recovery metadata | Identity module only |
| `public` workforce | Employee module | Departments and employee records | HR-authorized backend services |
| `public` kiosks | Kiosk module | Registered kiosk devices and credential metadata | Kiosk administration and device-auth service |
| `public` scheduling | Scheduling module | Shifts, assignments, holidays and leave | HR and scoped managers |
| `public` attendance | Attendance module | Immutable attendance events and correction records | Attendance application service |
| `biometrics` | Biometric module | Enrollment lifecycle and encrypted template metadata/ciphertext | Dedicated restricted DB role and service boundary |
| `public` audit | Audit module | Append-only security/business audit trail | Insert-only application path; tightly restricted read access |
| `public` notifications | Notification module | In-app/email delivery metadata | Notification service and recipient-scoped reads |

The table above is a logical ownership map. PostgreSQL schemas may be introduced incrementally; avoid creating empty schemas or granting broad cross-module access without a concrete migration.

## 4. Data dictionary

### Platform

| Table | Important columns | Constraints / notes |
|---|---|---|
| `company_profile` | `id`, `legal_name`, `display_name`, `default_timezone`, `created_at`, `updated_at` | Exactly one active company profile for this deployment; timezone defaults to `Africa/Nairobi`. Do not add tenant_id to every row for a single-company deployment. |
| `site_location` | `id`, `company_id`, `name`, `timezone`, `active` | One configured site initially; unique company/name. Keep the model capable of identifying the actual site without promising multi-site support. |

### Identity and access control

| Table | Important columns | Constraints / notes |
|---|---|---|
| `user_account` | `id`, `employee_id` nullable, `username`, `email`, `password_hash`, `status`, `password_changed_at`, `last_login_at`, timestamps | Unique normalized username and email; password hash only (adaptive algorithm); no plaintext password or reset token. Optional unique employee_id. |
| `role` | `id`, `code`, `name`, `description`, `system_role` | Unique immutable role code. Initial roles: SUPER_ADMIN, HR_MANAGER, DEPARTMENT_MANAGER, EMPLOYEE. |
| `user_role` | `user_id`, `role_id`, `assigned_by_user_id`, `assigned_at` | Composite primary key; assignment/revocation must be audited. |
| `manager_scope` | `user_id`, `department_id`, `granted_by_user_id`, `granted_at`, `revoked_at` | Scopes Department Manager access to assigned departments; enforce active scope at query/service boundary. |
| `account_recovery_token` | `id`, `user_id`, `token_hash`, `expires_at`, `consumed_at`, `created_at` | Store only token hash; single-use and short-lived; never expose token in logs. |
| `user_session` (or `refresh_token`) | `id`, `user_id`, `token_hash`, `expires_at`, `revoked_at`, `created_at`, `last_used_at` | Store opaque refresh/session token hashes only; support per-session and global revocation. Choose opaque refresh-token rotation over long-lived self-contained refresh JWTs. |

### Workforce

| Table | Important columns | Constraints / notes |
|---|---|---|
| `department` | `id`, `code`, `name`, `active`, timestamps | Unique normalized code; deactivation preferred to deletion when employees reference it. |
| `employee` | `id`, `employee_number`, `first_name`, `last_name`, optional `work_email`, optional `phone`, `department_id`, `employment_status`, `hire_date`, optional `termination_date`, timestamps | Unique employee_number; foreign key to department; status check; minimize personal data and define retention/deletion policy. Avoid copying login credentials into this table. |

### Kiosk fleet

| Table | Important columns | Constraints / notes |
|---|---|---|
| `kiosk_device` | `id`, `device_code`, `display_name`, `site_location_id`, `status`, `registered_at`, `last_seen_at`, `revoked_at`, timestamps | Unique device_code; only ACTIVE devices may submit attendance; record lifecycle and operator actions. |
| `kiosk_credential` | `id`, `kiosk_device_id`, `credential_fingerprint`, `credential_type`, `issued_at`, `expires_at`, `revoked_at`, `rotated_from_id` | Persist public-key/certificate fingerprint or verifier metadata, never reusable plaintext device secrets; support rotation and immediate revocation. |

### Biometric boundary (`biometrics` schema)

| Table | Important columns | Constraints / notes |
|---|---|---|
| `biometric_enrollment` | `id`, `employee_id`, `status`, `enrollment_method`, `model_id`, `model_version`, `approved_by_user_id`, `created_at`, `expires_at`, `withdrawn_at`, `deleted_at` | Records enrollment lifecycle and approvals, not raw captures. A lawful basis and retention policy must be approved before enabling enrollment. |
| `face_template` | `id`, `enrollment_id`, `template_ciphertext`, `encryption_key_version`, `template_format`, `model_id`, `model_version`, `created_at`, `retired_at` | Ciphertext only; key material stays in KMS/secret manager. No plaintext embeddings, image URLs, camera frames or templates in logs/backups outside approved encrypted controls. Strictly limit row access. |
| `recognition_attempt` (optional, minimized) | `id`, `request_id`, `kiosk_device_id`, `challenge_digest`, `result_code`, `model_version`, `occurred_at`, `expires_at` | Store only if needed for security/reliability; do not persist image, embedding, raw score or candidate list by default. Short retention. |

Do not interpret an enrollment row as proof that consent is the lawful basis. Legal review must determine the appropriate lawful basis, employee notice, alternatives, DPIA, controller/processor duties, cross-border transfers and retention/deletion obligations.

### Scheduling and attendance

| Table | Important columns | Constraints / notes |
|---|---|---|
| `shift` | `id`, `code`, `name`, `start_local_time`, `end_local_time`, `timezone`, `crosses_midnight`, `active` | Store local schedule semantics; explicitly model overnight shifts and DST-safe conversion even if the initial site timezone is fixed. |
| `shift_assignment` | `id`, `employee_id`, `shift_id`, `effective_from`, `effective_to`, `assigned_by_user_id` | Effective-dated assignment; prevent overlapping active assignments for the same employee unless policy explicitly allows them. |
| `holiday_calendar` | `id`, `holiday_date`, `name`, `site_location_id` | Unique site/date; distinguish public holidays from company-specific closure days. |
| `leave_request` | `id`, `employee_id`, `leave_type`, `start_date`, `end_date`, `status`, `requested_at`, `decided_by_user_id`, `decided_at` | Check start_date <= end_date; approval is an audited workflow; avoid storing unnecessary medical details. |
| `attendance_event` | `id`, `employee_id`, `kiosk_device_id`, `event_type`, `occurred_at`, `received_at`, `idempotency_key`, `recognition_reference`, `source`, `created_at` | Append-only; unique idempotency key in its defined scope; FK to active kiosk and employee; event type CHECK (CHECK_IN/CHECK_OUT); server generates received_at and authoritative occurred_at. |
| `attendance_correction` | `id`, `attendance_event_id`, `employee_id`, `requested_by_user_id`, `approved_by_user_id`, `reason_code`, `reason_text`, `proposed_time`, `status`, timestamps | Separate correction workflow; preserve original event; reason required; requester and approver separation for sensitive changes. |
| `attendance_day_summary` (derived) | `employee_id`, `local_date`, `first_in_at`, `last_out_at`, `worked_minutes`, `status`, `calculated_at` | Optional rebuildable projection/cache only. Never treat it as the source of truth; derive from events, schedules, leave and approved corrections. |

Attendance event idempotency must be defined for a kiosk request (unique `idempotency_key`, with a server-generated request/challenge ID). Additional domain constraints must prevent two concurrent open work sessions for the same employee. A database exclusion/partial unique strategy should be selected and integration-tested when the attendance engine is implemented. Do not use a naive uniqueness rule that would reject legitimate multiple shifts or split shifts.

### Audit and notifications

| Table | Important columns | Constraints / notes |
|---|---|---|
| `audit_event` | `id`, `sequence_no`, `actor_user_id`, `actor_kiosk_id`, `action`, `target_type`, `target_id`, `outcome`, `correlation_id`, `occurred_at`, `metadata_redacted`, `previous_hash`, `event_hash` | Append-only; no secrets, credentials, raw images or embeddings. Hash chaining detects alteration but is not independently tamper-proof without restricted privileges and external integrity anchoring. |
| `notification` | `id`, `recipient_user_id`, `channel`, `template_code`, `payload_redacted`, `status`, `created_at`, `sent_at`, `read_at` | Avoid sensitive biometric/attendance details in message payloads; recipient-scoped reads; delivery retries must be idempotent. |

## 5. Key constraints and index strategy

- UUID primary keys on domain entities; composite keys for pure join tables such as `user_role`.
- Unique normalized `employee_number`, `username`, `email`, `department.code`, `kiosk.device_code` and credential fingerprint where appropriate.
- Foreign keys use explicit delete behavior. Prefer RESTRICT for historical attendance, audit, employee and kiosk references. Do not cascade-delete attendance or audit history.
- Check constraints for enumerated statuses, event types, date ranges, expiry ordering and non-negative durations.
- Partial unique indexes for active records, where the domain permits one active value.
- Attendance indexes should support employee/date history, kiosk/time diagnostics and HR date-range reporting, typically on `(employee_id, occurred_at DESC)`, `(kiosk_device_id, received_at DESC)`, plus unique idempotency key.
- Audit indexes should support actor/time, target/time and correlation ID lookups.
- Avoid indexing every column. Confirm high-volume indexes against representative query plans and load tests.

## 6. Data classification and retention

| Classification | Examples | Required handling |
|---|---|---|
| Public/operational | Health status, non-sensitive version info | Safe to expose only through intentionally public endpoints |
| Internal | Department codes, shift definitions, kiosk display names | Authenticated access; least privilege |
| Confidential personal | Employee details, leave metadata, attendance history | Role- and purpose-limited access; encryption in transit/at rest; retention schedule |
| Special-category biometric | Encrypted face templates, enrollment metadata, matching data | Separate schema and grants; encryption with managed keys; strict audit; DPIA/legal gate; short defined retention; verified deletion |

A retention schedule must be approved before production enrollment. It must specify active employee, departed employee, failed enrollment, withdrawn enrollment, attendance and audit retention, legal holds, backup expiry and verified deletion. Do not invent statutory retention periods in code; obtain Kenyan legal/privacy review.

## 7. Migration sequencing

F08 approves the logical design only. Implement schema in small, reviewable Liquibase changesets with `author="robin"`:

1. F09: identity, role and account-security schema (only after this design review).
2. Workforce tables and employee/department constraints.
3. Kiosk registry and credential metadata.
4. Scheduling and leave.
5. Attendance events and correction workflow.
6. Biometric schema only after DPIA, lawful-basis, model and key-management decisions.
7. Audit and notification tables with append-only/least-privilege grants.

Every migration must be tested against a fresh PostgreSQL database and an upgrade path from the current baseline. Migration credentials must be separate from the runtime database role. Do not put real employee or biometric data in test fixtures.

## 8. Open decisions before implementation

- Final employee identifier format and HR source-of-truth/import process.
- Whether employee email is mandatory and whether email or username is the login identifier.
- Authentication strategy (opaque rotating refresh tokens vs another reviewed session design), MFA policy and lockout thresholds.
- Exact kiosk credential type after kiosk hardware/runtime selection.
- Shift policy for grace periods, overnight work, split shifts, breaks and overtime.
- Attendance correction approval policy and employee dispute process.
- Lawful basis, DPIA, employee notice, alternative attendance process and biometric retention/deletion policy.
- Template encryption/KMS design, key rotation and disaster-recovery controls.
- Audit hash anchoring and external immutable log destination.

## 9. Review checklist

- [ ] Backend module owners and table boundaries reviewed.
- [ ] ERD and data dictionary reviewed by backend implementers.
- [ ] HR validates employee, shift, leave and correction semantics.
- [ ] Security review validates role scope, kiosk identity and biometric isolation.
- [ ] Privacy/legal review approves lawful basis, DPIA, notice, alternative, retention and deletion before biometric tables are enabled.
- [ ] Query/index design reviewed against expected 500+ employee and multi-kiosk workload.
- [ ] F09 issue updated to Liquibase; no Flyway migration is introduced.
