# FaceAttend — Threat Model

**Status:** Proposed for security/privacy review
**Scope:** Kiosk, backend, recognition, database and administrative workflows

## 1. Security objectives

1. Attendance is accepted only for an active registered kiosk and authorized employee/action.
2. Recognition evidence cannot create attendance or prove kiosk identity/location.
3. Duplicate, replayed and out-of-order requests do not create duplicate events.
4. Sensitive biometric and employee data is minimized, access-controlled and retained only under approved policy.
5. Security or availability failures fail safely and route to a documented manual process.

## 2. Assets and trust boundaries

| Asset | Protection need |
|---|---|
| Employee and employee-number records | Confidentiality, integrity and purpose-limited access |
| Face templates and enrollment lifecycle | Special-category protection, encryption, strict access and DPIA |
| Kiosk credentials/private keys | Confidentiality, revocation and rotation |
| Recognition assertions | Integrity, authenticity, expiry and request binding |
| Attendance events/corrections | Integrity, append-only history and auditability |
| Audit records | Tamper detection, restricted modification and retained accountability |

Main boundaries: employee to kiosk, kiosk to backend, backend to recognition, staff UI to backend, backend to PostgreSQL, and operations to deployed services.

## 3. Threat scenarios

| ID | Threat | Attack or misuse | Required controls | Verification |
|---|---|---|---|---|
| TM-01 | Printed photo, replay or presentation attack | Employee or attacker presents a photo/video or mask | Liveness/PAD evaluation on target hardware; challenge binding; uncertain match fails closed; human fallback | Adversarial test set, measured spoof acceptance, hardware/environment evaluation |
| TM-02 | Stolen or copied kiosk credential | Attacker submits requests from a different device | Non-exportable key/certificate where feasible, provisioning, credential rotation, immediate revocation and anomaly/rate limits | Negative identity tests, credential rotation/revocation tests |
| TM-03 | Unknown or inactive kiosk | Personal phone or removed kiosk clocks attendance | Independent active-device authentication and site registration; backend rejects before policy/evidence processing | API deny tests for unknown, suspended and revoked devices |
| TM-04 | Forged recognition result | Attacker or compromised component sends `matched=true` | Authenticated service identity, signed/verified assertion, nonce/request/device binding and expiry | Replay/forgery/expiry/schema tests |
| TM-05 | Replay or duplicate attendance request | Repeated HTTP request or delayed retry creates duplicate event | Idempotency key scope, request digest, nonce/challenge and database uniqueness | Concurrent retry and duplicate-request integration tests |
| TM-06 | False or stale timestamp/location claim | Client claims location or authoritative clock time | Server-generated timestamps; backend kiosk/site state; GPS/MAC are not primary proof | Boundary tests for caller timestamps and unregistered locations |
| TM-07 | Insider enrollment misuse | Admin enrolls wrong employee or activates template improperly | Identity proofing, separate approval, role scope, audit and correction/revoke workflow | Authorization and separation-of-duty tests |
| TM-08 | Unauthorized correction | User alters or deletes attendance outside approval | Immutable source event, approval workflow, reason, dual authorization and append-only audit | Negative RBAC and correction workflow tests |
| TM-09 | Template theft or misuse | Database or service compromise exposes biometric material | Managed encryption, restricted schema/roles, short retention, key separation and access audit | Access-control review and no-template-in-log tests |
| TM-10 | Database compromise | Employee or attendance data stolen or altered | Parameterized access, least privilege, network isolation, encryption, backups and integrity controls | Migration/security test, restore test and audit review |
| TM-11 | Service, network, camera or power outage | Attendance unavailable or missing | Health monitoring, offline/manual fallback, reconciliation and incident runbooks | Restore, outage and reconciliation drills |
| TM-12 | Model or camera bias | Unequal false reject/accept behavior | Representative test population, disaggregated performance review, thresholds and supervised fallback | Pre-production performance and bias review |
| TM-13 | Insider audit tampering | Audit records changed or deleted | Restricted database role, append-only design and external integrity anchoring decision | Privilege and audit review |
| TM-14 | Supply-chain compromise | Dependency or image introduces malicious behavior | Pinned dependencies, CI scanning, SBOM and reviewed updates | OSV/dependency and build checks |

## 4. Privacy and misuse analysis

- Raw camera frames are transient and discarded without an approved retention purpose.
- Template access is limited to authorized enrollment and verification paths.
- Employee notice, lawful basis, DPIA outcome, alternatives and data rights handling must be documented before processing.
- No automated decision may penalize an employee solely because biometric verification failed; approved manual fallback is available.
- Recognition model or vendor selection requires licence, provenance, bias and processor review.
- Access to sensitive records is purpose-limited and reviewed.

## 5. Residual risks and production gates

| Gate | Evidence required |
|---|---|
| Kiosk identity | Hardware, credential-protection and revocation design approved |
| Recognition/liveness | Target-hardware benchmarks and representative adversarial testing passed |
| Privacy/legal | Lawful basis, DPIA, notice, alternative and retention/deletion approved |
| Availability | Service SLO, RPO/RTO, backup restore and outage runbooks approved |
| Operations | Provisioning, incident, key rotation and insider-abuse procedures tested |

No live biometric enrollment or production attendance processing is enabled by this issue.
