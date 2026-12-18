# FaceAttend — Implementation Requirements

**Status:** Proposed specification for issue #1 review
**Scope:** One company, one physical site, more than 500 employees, multiple registered kiosks
**Production gate:** Approval of this document and the privacy/security review is required before live biometric processing

## 1. Product and role requirements

FaceAttend is a kiosk-only attendance platform. The backend is the system of record; the recognition service is a verification dependency and may not create or approve attendance events.

| Role | Allowed capabilities |
|---|---|
| Super Admin | Manage roles, platform configuration and the kiosk fleet; no unreviewed bypass of attendance policy |
| HR Manager | Manage employees, shifts and attendance; request/approve corrections according to separation-of-duty policy |
| Department Manager | View only assigned-department attendance and reports |
| Employee | Clock attendance at a registered kiosk; optionally view only own history |
| Kiosk Device | Submit kiosk-authenticated challenge and attendance requests; no staff administration |

The backend verifies authorization and kiosk state for every protected operation.

## 2. Functional requirements

### Employee, department and enrollment

- FR-01: HR may create, update, deactivate and reactivate employee records; employee numbers are unique.
- FR-02: HR may manage departments and assigned department scopes.
- FR-03: Employee enrollment requires an authorized HR workflow, employee identity proofing, an auditable approval and a cancellable/repeatable controlled process.
- FR-04: No employee is admitted to automated attendance unless employment status and required enrollment state permit it.

### Kiosk and recognition

- FR-05: Every kiosk has a unique registration, active/revoked state and independent credential.
- FR-06: Backend authorization accepts attendance only from an active kiosk registered for the configured company/location.
- FR-07: Face matching and liveness are advisory verification evidence, never kiosk identity or location proof.
- FR-08: Recognition output must be authenticated, short-lived, bound to the originating kiosk and challenge/request, and schema-validated by the backend.
- FR-09: A client-supplied `faceMatched=true`, liveness claim or location claim has no authority.
- FR-10: Unknown, inactive or revoked kiosks are rejected before biometric processing.

### Attendance policy

- FR-11: Attendance events are immutable `CHECK_IN` or `CHECK_OUT` records created by the backend with server-generated UTC timestamps.
- FR-12: The system prevents duplicate processing through idempotency and prevents concurrent duplicate open sessions using database-enforced constraints.
- FR-13: Shifts may start before and end after midnight. HR must approve grace periods, breaks, split shifts and overtime semantics before those rules are implemented.
- FR-14: Holidays and approved leave affect derived summaries but do not silently rewrite source events.
- FR-15: Corrections are separate records with requester, approver, reason, proposed value and audit history; source events are retained.
- FR-16: Sensitive correction and approval workflows require separation of duties and reason codes.
- FR-17: Manual fallback attendance is allowed only through a documented HR-supervised process and later reconciled with audit evidence.

### Reporting and operations

- FR-18: Authorized staff may view date-range and department attendance records and approved exports.
- FR-19: Employees may view only their own history if the company enables that feature.
- FR-20: Operators may view kiosk health and maintenance state without exposure to secrets or biometric payloads.
- FR-21: Notifications do not include raw biometric data or unnecessary attendance-sensitive detail.

## 3. API contract requirements

- All public REST routes are versioned under `/api/v1`.
- Request and response bodies use DTOs; persistence entities are not serialized.
- Jakarta Bean Validation rejects malformed or untrusted input.
- RFC 9457 Problem Details is the established error format.
- Safe errors omit stack traces, SQL text, secrets and biometric values.
- Every response includes a server-generated `X-Correlation-ID`; every audit record includes the correlation identifier.
- State-changing attendance requests require an idempotency key with the kiosk request scope documented before implementation.
- Retries with the same key and payload return the original outcome without duplicate events.
- Retries with the same key and different payload are rejected.
- Server-generated fields such as timestamps, employee identity and kiosk identity cannot be trusted from the caller.
- Recognition assertions expire and are bound to the request, kiosk and challenge nonce.

## 4. Event ownership

| Event or record | Owner | Non-owners |
|---|---|---|
| Attendance event | Backend PostgreSQL transaction | Recognition service and frontend |
| Attendance correction | Backend approved workflow | Kiosk and recognition service |
| Kiosk registration/credential state | Backend; provisioning performed by authorized administrator | Recognition and employee UI |
| Recognition verification evidence | Recognition service produces; backend validates and retains no more than policy permits | Kiosk is not authoritative |
| Audit event | Backend append-only audit path | Clients and recognition service |
| Employee, shift and department policy | Backend/HR-authorized workflow | Kiosk |

## 5. Data and privacy requirements

- D-01: Raw camera frames and raw face images are not retained by default.
- D-02: Encrypted templates require an approved lawful basis, DPIA decision, key design, access restrictions and retention/deletion policy.
- D-03: Employee transparency and alternative attendance arrangements are required before collection.
- D-04: Controller/processor duties, hosting region, vendor processors and cross-border transfers require Kenyan legal/privacy review.
- D-05: Passwords, recovery tokens, kiosk credentials, camera frames and embeddings must not appear in logs or source code.
- D-06: Departed employee, failed enrollment and revoked kiosk data must follow an approved deletion schedule.
- D-07: A production backup must expire or be restored under the approved retention/legal-hold policy.

## 6. Non-functional requirements

| ID | Requirement |
|---|---|
| NFR-01 Security | TLS in transit, managed secrets, least-privilege database roles and backend authorization for every protected operation |
| NFR-02 Integrity | Append-only attendance/audit history and database constraints for duplicates and referential integrity |
| NFR-03 Availability | Visible degraded/offline states and a manual fallback; exact SLO must be approved before production |
| NFR-04 Performance | Support 500+ employee records and multi-kiosk burst load; arrival burst and p95 latency targets require measurement and approval |
| NFR-05 Recovery | Provisionally RPO ≤24 hours and RTO ≤4 hours; these targets require company/IT approval and restore testing |
| NFR-06 Privacy | Data minimization, purpose limitation, short-lived processing, approved retention and verified deletion |
| NFR-07 Observability | Structured logs, correlation IDs, health/readiness and alerting without biometric payloads |
| NFR-08 Accessibility | High-contrast, touch-friendly kiosk prompts and accessible error states |
| NFR-09 Maintainability | Automated CI, versioned APIs, Liquibase migrations and documented runbooks |
| NFR-10 Portability | No implementation may assume a single vendor or permanent physical location without an approved architecture decision |

## 7. Acceptance and verification checklist

- [ ] Stakeholders approve the scope and role requirements.
- [ ] Security/privacy owners review the trust boundaries and threat model.
- [ ] HR approves employee, shift, correction and fallback semantics.
- [ ] IT approves hosting, backup and operational targets.
- [ ] API version, error, idempotency and event ownership contracts are reviewed.
- [ ] Every open decision has an owner and gate.
- [ ] Architecture and container diagrams are committed.
- [ ] No live biometric processing or production enrollment is enabled.
