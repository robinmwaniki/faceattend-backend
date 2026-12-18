# FaceAttend — System Architecture & Requirements Baseline

**Status:** Architecture baseline v0.2 — proposed for stakeholder review
**Date:** 2026-12-01  
**Scope:** One company, one physical location, 500+ employees, multiple fixed attendance kiosks  
**Repositories:** `faceattend-backend`, `faceattend-frontend`, `faceattend-recognition`

> This document records confirmed decisions separately from proposals and unresolved decisions. It is not authorization to collect live biometric data or purchase hardware. Production biometric processing is gated on privacy/legal review, model licensing, hardware evaluation and company approval.

## 1. Confirmed decisions

| Area | Decision |
|---|---|
| Product | FaceAttend employee attendance system |
| Deployment scope | One company at one physical location |
| Workforce | More than 500 employees |
| Kiosks | Multiple fixed, registered kiosks |
| Attendance channel | Kiosk-only; personal phones and unregistered devices must not clock attendance |
| Backend | Java 21, Spring Boot, modular monolith |
| Database | PostgreSQL, schema managed with Liquibase |
| Web UI | React, TypeScript, Vite |
| Recognition | Python and OpenCV service; model not yet selected |
| Source control | Three separate private GitHub repositories |
| Branching | `main` for releases; `develop` for integration; issue branches and pull requests |
| Business timezone | `Africa/Nairobi`; persist instants in UTC |

## 2. Goals and non-goals

### Goals
- Provide reliable, auditable employee check-in and check-out at registered kiosks.
- Support HR and management workflows for employee administration, schedules, attendance review and reporting.
- Authenticate the kiosk independently from the employee's face verification.
- Prevent duplicate/concurrent attendance events and preserve an immutable event history.
- Protect employee and biometric data with least privilege, encryption, retention controls and auditable access.
- Continue recording attendance through an approved manual fallback when the technology is unavailable.

### Non-goals for the first release
- Attendance from personal phones, personal browsers or arbitrary devices.
- Multi-company tenancy or multi-location deployment.
- Payroll processing.
- Selecting a face-recognition model or camera before evaluation.
- Continuous video surveillance or default storage of raw camera footage.
- Replacing HR policy or employment-law decisions with automated face matching.

## 3. Actors and permissions

| Actor | Intended permissions |
|---|---|
| Super Admin | System configuration, account/role administration, kiosk fleet and security oversight |
| HR Manager | Employee lifecycle, enrollment authorization, attendance review, approved corrections and reports |
| Department Manager | Read attendance and reports only for assigned department(s) |
| Employee | Use a kiosk to clock attendance; view own attendance history if enabled |
| Kiosk Device | Submit authenticated capture/attendance requests; no general administrative access |
| Recognition Service | Perform image-quality, face-match and liveness processing; no authority to create attendance records |

All permissions are enforced by the backend. Hiding a button or route in the frontend is not authorization.

## 4. High-level architecture

### Context diagram

```mermaid
flowchart TB
    EMP[Employees] -->|Use kiosk to clock attendance| K[Kiosk runtime]
    HR[HR and department managers] -->|Administer staff and review attendance| UI[React web UI]
    IT[Company IT / administrators] -->|Provision and operate kiosks| UI
    PRIV[Privacy/legal and security reviewers] -->|Review controls and approve gates| UI
    UI -->|HTTPS staff APIs| API[FaceAttend backend]
    K -->|HTTPS device API| API
    API -->|Authenticated recognition request| REC[Recognition service]
    REC -->|Bounded verification assertion| API
    API --> DB[(PostgreSQL)]
    API --> EXT[Notifications and reporting integrations]
```

### Container diagram

```mermaid
flowchart LR
    subgraph Staff and operations
        UI[React / TypeScript admin and employee UI]
    end
    subgraph Kiosk at the physical site
        KR[Kiosk runtime]
        CAM[Camera]
        KR --> CAM
    end
    subgraph FaceAttend deployment
        API[Spring Boot modular-monolith backend]
        PG[(PostgreSQL)]
        REC[Python recognition container/service]
    end
    UI -->|HTTPS /api/v1| API
    KR -->|HTTPS device-authenticated /api/v1| API
    API -->|TLS; service identity| REC
    REC -->|Authenticated, expiring result| API
    API -->|JDBC| PG
    API -->|Redacted notifications| MSG[Email/in-app adapter]
```

The system is split into three deployable codebases. The backend is the system of record and remains a modular monolith for business workflows. The recognition service is separated because biometric processing has a distinct runtime, dependency and security boundary.

```mermaid
flowchart LR
    HR[HR / Managers] --> WEB[React Admin & Employee UI]
    EMP[Employee] --> KIOSK[Registered Kiosk Runtime]
    CAM[Camera] --> KIOSK
    WEB -->|HTTPS + staff auth| API[Spring Boot Backend]
    KIOSK -->|HTTPS + device identity| API
    API -->|Authenticated internal request| REC[Python Recognition Service]
    REC -->|Bounded verification assertion| API
    API --> DB[(PostgreSQL)]
    API --> AUD[Audit Events]
    API --> MSG[Notification / Reporting adapters]
```

### Component responsibilities

**Backend — `faceattend-backend`**
- Identity, staff authentication, RBAC and account lifecycle.
- Employee and department records.
- Kiosk registration, device identity, activation and revocation.
- Enrollment authorization and biometric-template metadata/lifecycle.
- Attendance event ingestion, duplicate prevention, schedules and corrections.
- Reporting, notifications, audit records, health and operational endpoints.
- Owns all authoritative attendance state and timestamps.

**Frontend — `faceattend-frontend`**
- Kiosk-facing user experience and, when approved, HR/employee web screens.
- Camera interaction only through the approved kiosk runtime and browser/device permission boundary.
- Calls backend APIs; displays backend decisions and error states.
- Contains no device secret, biometric encryption key or privileged service credential.
- Is not trusted to decide whether a kiosk, employee or recognition result is valid.

**Recognition — `faceattend-recognition`**
- Image quality checks, face detection, embedding generation, one-to-one verification and liveness/presentation-attack detection.
- Returns a narrow, versioned result to the backend.
- Does not connect directly to the attendance database and cannot create attendance events.
- Does not log or persist raw captures or embeddings by default.
- Model choice is blocked pending documented licence, provenance, performance and security evaluation.

## 5. Core attendance request flow

```mermaid
sequenceDiagram
    participant E as Employee
    participant K as Registered kiosk
    participant B as Spring Boot backend
    participant R as Recognition service
    participant D as PostgreSQL

    E->>K: Start check-in/out
    K->>B: Request with device identity + nonce
    B->>D: Validate kiosk status and policy
    D-->>B: Active registered kiosk
    B-->>K: Short-lived capture challenge
    K->>R: Capture payload + challenge (through trusted backend path)
    R->>R: Quality, face verification and liveness checks
    R-->>B: Bounded result bound to challenge/device/request
    B->>B: Validate assertion, employee status and attendance rules
    B->>D: Transactionally record immutable event
    D-->>B: Commit result
    B-->>K: Accepted / rejected + safe reason
    K-->>E: Show result
```

The diagram is a logical flow, not a final transport design. Before implementation, the team must specify how camera bytes reach the recognition service, how challenges/nonces prevent replay, and how the recognition response is authenticated. A kiosk must never be allowed to submit a client-controlled `faceMatched=true` flag.

### Required invariants
1. An attendance event is accepted only from an active, registered kiosk assigned to this company/location.
2. Kiosk identity is validated independently of face verification.
3. Recognition output is authenticated, short-lived, bound to a unique challenge/request and checked by the backend.
4. The backend verifies employee status, attendance policy and authorization before writing an event.
5. Event timestamps are generated server-side and stored as UTC instants.
6. Database constraints and transactional logic prevent multiple active sessions and duplicate event processing.
7. Events are immutable. Corrections are separate, reasoned, authorized and audited records.
8. Recognition failure, poor image quality, uncertain match or unavailable dependencies must not silently create attendance.
9. A documented manual attendance fallback must protect employees during system or kiosk outages.

## 6. Trust boundaries and security controls

| Boundary | Threat | Required control |
|---|---|---|
| Employee ↔ kiosk | Photo/video replay, coercion, shoulder surfing | Liveness evaluation, clear prompts, privacy-aware physical placement, safe failure |
| Kiosk ↔ backend | Unknown device, stolen kiosk, replay, credential theft | Unique device identity, secure provisioning, rotation/revocation, nonce/idempotency, TLS |
| Backend ↔ recognition | Forged result, service compromise, replay | Authenticated internal channel, scoped service identity, challenge-bound signed/authenticated result, strict schema and expiry validation |
| Frontend ↔ backend | API tampering, privilege escalation | Backend RBAC, input validation, CSRF/CORS policy as applicable, rate limits |
| Backend ↔ database | Injection, over-privilege, data theft | Parameterized queries, least-privilege DB roles, encryption, backups, audit |
| Operations | Insider misuse, secret leakage, supply-chain compromise | Separation of duties, secret manager, audit review, dependency scanning, incident runbooks |

### Kiosk identity
- Every physical kiosk has a unique backend registration and device identity.
- Provisioning must be controlled by an authorized administrator.
- Device credentials must not be embedded in JavaScript bundles, source code or public configuration.
- Store device secrets in OS-protected credential storage or use an appropriate device certificate/private-key mechanism after hardware/runtime selection.
- Support immediate revocation, replacement and credential rotation.
- Heartbeats are authenticated; stale/offline status is visible to operators.
- IP allowlists and network segmentation may add defense in depth but are not proof of kiosk identity or employee presence.
- GPS and MAC address are not accepted as primary proof of attendance location.

### Biometric decision boundary
Face matching answers whether a captured face is sufficiently similar to an enrolled template; it does not prove that the request originated from an approved kiosk. Liveness reduces presentation attacks but must be measured on the actual camera and environment. No liveness method is assumed to be perfect.

## 7. Data domains and ownership

The following is a logical domain inventory, not a finalized physical schema. Detailed keys, constraints, retention and indexing belong in F08.

| Domain | Candidate records | Owner |
|---|---|---|
| Identity and access | users, roles, user_roles, sessions/reset metadata | Backend |
| Workforce | employees, departments, employment status/history | Backend |
| Kiosk fleet | kiosks, credential metadata, device status/heartbeat | Backend |
| Biometrics | enrollment sessions, encrypted face-template records, model version metadata | Backend owns lifecycle; recognition processes transient input |
| Time and attendance | shifts, holidays, attendance events, derived attendance records, corrections | Backend |
| Operations | notifications, audit logs, maintenance tickets, health/backup records | Backend/operations |

### Data handling principles
- Use opaque UUID identifiers for internal entities unless a documented integration requires otherwise.
- Store timestamps as UTC instants; convert to `Africa/Nairobi` for business display and schedule interpretation.
- Separate biometric templates from general employee profile data and tightly restrict access.
- Encrypt sensitive data in transit and at rest; define key ownership, rotation and recovery before production.
- Do not log passwords, tokens, raw face images, embeddings or full sensitive payloads.
- Raw camera frames are transient and discarded after processing unless a separately approved, justified retention purpose exists.
- Define retention periods by data category and enforce deletion, including backup expiry and legal holds.
- Keep an audit trail for enrollment, template access/deletion, kiosk provisioning, attendance corrections, role changes and administrative actions.

## 8. Functional requirements

**FR-01 Employee administration:** authorized HR can create, update, deactivate and reactivate employee records; employee numbers are unique.

**FR-02 Department administration:** authorized users can manage departments and assignments; department managers are scoped to assigned departments.

**FR-03 Enrollment governance:** enrollment is initiated/approved by an authorized role, linked to an employee, auditable, cancellable and repeatable under controlled re-enrollment.

**FR-04 Kiosk management:** authorized administrators can provision, activate, suspend, revoke and monitor multiple kiosks at the single company location.

**FR-05 Kiosk-only attendance:** all check-in/out submissions require an active registered kiosk identity. Personal phones and unregistered devices are rejected.

**FR-06 Identity verification:** the recognition service evaluates image quality, face match and liveness using an approved model/hardware configuration. Uncertain results fail safely.

**FR-07 Attendance events:** backend records check-in/out events transactionally, prevents duplicates and maintains a traceable event history.

**FR-08 Scheduling:** support assigned shifts, grace periods, overnight shifts and company holidays, subject to HR policy confirmation.

**FR-09 Corrections:** authorized HR can request/approve corrections with reason and audit trail; source events remain immutable.

**FR-10 Reporting:** authorized users can view daily/weekly/monthly attendance, department summaries and approved exports.

**FR-11 Employee history:** employees may view only their own attendance history if this feature is enabled by the company.

**FR-12 Operations:** monitor kiosk/service health, record maintenance tickets, back up the database and rehearse restoration.

**FR-13 Fallback:** provide a documented manual attendance process during outages, with later reconciliation and audit.

## 9. Non-functional requirements and targets to validate

These are initial engineering targets for discussion, not contractual service levels.

| Area | Initial target / requirement |
|---|---|
| Scale | Support 500+ employee records and multiple simultaneous kiosks; size using peak arrival/departure burst, not headcount alone |
| Availability | Define service-hours target with company; provide visible degraded/offline states and manual fallback |
| Latency | Establish end-to-end p95 target after camera/model/hardware benchmark; do not promise before measurement |
| Correctness | No duplicate active attendance session; transactional event persistence and idempotent retry behavior |
| Security | TLS in transit, encryption at rest, least privilege, backend RBAC, device revocation and auditable privileged actions |
| Privacy | Data minimization, purpose limitation, retention/deletion, transparency and privacy review before live biometric processing |
| Recovery | Provisional discussion targets: RPO ≤24 hours and RTO ≤4 hours; validate with company and infrastructure provider |
| Observability | Health/readiness, structured logs, correlation IDs and alerts without biometric payload leakage |
| Accessibility | Clear, high-contrast kiosk prompts, accessible error states and suitable touch targets |
| Maintainability | Automated CI, migration discipline, API versioning, documented runbooks and reproducible local setup |

## 10. Threat model — initial register

| Threat | Impact | Initial mitigation / verification |
|---|---|---|
| Printed photo or screen replay | Impersonation | Liveness/PAD evaluation on target hardware; adversarial test set and measured attack acceptance |
| Unknown/personal device submits attendance | False location/presence | Device-bound kiosk authentication; backend rejects unregistered devices |
| Kiosk stolen or compromised | Credential misuse | OS-protected keys, least privilege, remote revocation, kiosk lockdown and replacement procedure |
| Device credential copied | Unauthorized requests | Non-exportable device key where feasible, rotation, request nonce, rate limits and anomaly alerts |
| Recognition result forged/replayed | False acceptance | Authenticated service identity, challenge-bound result, expiry, request binding and backend validation |
| Employee template theft | Biometric privacy harm | Encryption, access segregation, key management, audit, retention and deletion |
| Insider abuses enrollment or corrections | Fraud/privacy breach | Separation of duties, reason/approval workflow, audit review and restricted access |
| Database compromise | Workforce/attendance exposure | Least privilege, encryption, network isolation, backups and incident response |
| Service/network/power/camera outage | Missing attendance | Manual fallback, kiosk health monitoring, recovery runbooks and reconciliation |
| Model bias or poor environmental performance | Unequal false rejects/accepts | Representative evaluation, subgroup performance review, human fallback and periodic monitoring |
| Dependency/supply-chain compromise | Service compromise | Dependency pinning, scanning, SBOM, reviewed updates and deployment controls |

## 11. Privacy, legal and governance gate

Biometric information is sensitive personal data and requires heightened protection. Before enrolling employees or processing live biometric data, the company must obtain qualified Kenyan privacy/legal review of the applicable Data Protection Act requirements and ODPC guidance. The review must determine and document:
- the lawful basis and purpose for each processing activity;
- whether a Data Protection Impact Assessment (DPIA) is required and complete it where required;
- employee-facing transparency notices and how rights requests are handled;
- whether an alternative/manual attendance route is necessary and how it works without penalizing employees for technical or biometric failure;
- controller/processor responsibilities, hosting location and cross-border transfer implications;
- access controls, retention periods, deletion and breach response;
- whether any vendor/model licence or processor contract permits the intended commercial biometric use.

Do not assume employee consent is automatically the correct or sufficient lawful basis. Do not start live biometric enrollment or production processing until the company has approved the documented privacy/legal position.

## 12. Failure and fallback behavior

| Failure | System behavior |
|---|---|
| Kiosk offline | Show offline state; use approved manual attendance register/process; sync/reconcile later with audit |
| Backend unavailable | Do not fabricate a successful online attendance event; invoke manual fallback |
| Recognition unavailable | Do not auto-accept; offer the approved HR-supervised fallback |
| Camera disconnected/poor image | Explain retry; do not create event; escalate if persistent |
| Face match uncertain or liveness fails | Reject automated attempt safely; provide supervised alternative |
| Kiosk compromised/lost | Revoke device identity immediately; use another active kiosk or manual fallback |
| Database/backup incident | Follow incident and restore runbook; reconcile manual records under approval |
| Duplicate/retried request | Idempotent response; never create a second event |

## 13. Open decisions — must be resolved before relevant implementation

| Decision | Owner / input needed | Gate |
|---|---|---|
| Kiosk hardware form factor and operating system | Company IT + project team | Before kiosk runtime/device security implementation |
| Camera type, lens, IR/depth capability and mounting | Hardware evaluation with actual site lighting | Before liveness/hardware selection |
| Peak arrival/departure burst and number of simultaneous kiosks | HR/operations | Before performance sizing |
| Employee identity proofing and enrollment procedure | HR/security | Before enrollment |
| Recognition model and commercial licence | Engineering/legal review | Before embedding implementation |
| Liveness/PAD method and acceptance thresholds | Engineering + security + hardware test | Before biometric pilot |
| Hosting provider, region, network and backup design | Company IT/security | Before deployment |
| Attendance policy: shifts, grace, breaks, overnight shifts, corrections | HR | Before attendance rules |
| Biometric and attendance retention periods | Privacy/legal + HR | Before live data collection |
| Lawful basis, DPIA decision, notices and employee alternative | Company privacy/legal lead | Before live biometric processing |
| Availability, latency, RPO/RTO service targets | Company sponsor + IT | Before production sign-off |

## 14. Delivery and change control

- Work from a dedicated issue branch, e.g. `feature/issue-6-architecture-baseline`.
- Open a pull request into `develop`; do not commit feature work directly to `main`.
- CI must pass before merge. Do not bypass failed checks.
- Backend API contracts are versioned and documented; frontend and recognition integrations consume those contracts.
- Any change to a security boundary, biometric data flow, retention rule or attendance invariant requires architecture review.
- A successful build is not production readiness. Production requires privacy approval, security testing, performance evidence, backup/restore drills, pilot acceptance and company sign-off.

## 15. Traceability to roadmap

This baseline supports the detailed work tracked in the FaceAttend GitHub issues, including:
- F02–F07: service foundations, local environment, migrations and CI;
- F08–F16: data architecture, identity, access and employee lifecycle;
- F18–F22: kiosk identity and fleet operations;
- F23–F29: camera, enrollment, model evaluation, verification, liveness and biometric protection;
- F30–F37: attendance event and policy engine;
- F38–F47: kiosk, HR and employee interfaces, reports and notifications;
- F48–F60: maintenance, resilience, security, privacy, deployment and pilot readiness.

**Approval required:** project sponsor, HR owner, IT/security owner and the company's privacy/legal representative should review this baseline before the dependent implementation issues proceed.
