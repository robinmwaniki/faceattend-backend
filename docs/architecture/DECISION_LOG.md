# FaceAttend — Open Decision Log

**Status:** Proposed; unresolved decisions do not authorize implementation
**Related issue:** #1

All decisions must record the approver, date, alternatives considered and the evidence used to decide.

| ID | Decision | Owner | Required input | Decision gate |
|---|---|---|---|---|
| DD-01 | Kiosk hardware form factor and operating system | Company IT + project team | Security, manageability, camera and service support | Before kiosk runtime and credential implementation |
| DD-02 | Camera, lens, IR/depth and mounting | IT + hardware evaluation | Target lighting, camera position and PAD suitability | Before liveness/hardware selection |
| DD-03 | Peak check-in/out burst and number of kiosks | HR operations + IT | Headcount distribution and arrival/departure measurements | Before performance sizing |
| DD-04 | Employee identity proofing and enrollment process | HR + security | Source of truth and onboarding process | Before enrollment implementation |
| DD-05 | Recognition model and commercial license | Engineering + legal/privacy | Accuracy, bias, licence, provenance and vendor terms | Before recognition integration |
| DD-06 | Liveness/PAD approach and thresholds | Security + engineering + hardware | Target-hardware attacks and false rejection/acceptance tests | Before biometric pilot |
| DD-07 | Hosting provider, region, network and backups | Company IT + security | Cost, disaster recovery and Kenyan transfer constraints | Before production deployment |
| DD-08 | Shifts, grace periods, breaks, overnight shifts and overtime | HR | Current policy and employment terms | Before schedule/attendance rules |
| DD-09 | Correction approval and employee dispute process | HR + legal | Policy, separation of duties and appeal route | Before correction workflow |
| DD-10 | Biometric, employee and attendance retention | Privacy/legal + HR | Statutory, contract and operational requirements | Before live data collection |
| DD-11 | Lawful basis, DPIA decision, employee notice and alternative | Privacy/legal representative | Kenyan DPA/ODPC guidance and company process | Before live biometric processing |
| DD-12 | Availability, latency, RPO and RTO targets | Sponsor + IT | Business hours and restore expectations | Before production sign-off |
| DD-13 | Template encryption/KMS, key rotation and recovery | Security + IT | Hosting capability and insider-risk controls | Before template implementation |
| DD-14 | Audit integrity and external log anchoring | Security + operations | Threat and retention requirements | Before audit production use |

## Decision record format

Every resolved item should be appended here using:

```markdown
### DD-XX — Decision title

- **Status:** Approved / Rejected / Superseded
- **Decision:** ...
- **Decided by:** ...
- **Date:** YYYY-MM-DD
- **Evidence:** links to review, benchmark or policy
- **Consequences:** implementation and operational effects
```
