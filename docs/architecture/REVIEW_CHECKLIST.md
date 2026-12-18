# FaceAttend — Issue #1 Architecture and Requirements Review

**Status:** Pending stakeholder approval
**Definition of done:** Approved requirements, architecture, threat model and decision log committed and reviewed

No review item is complete by merely having a document committed. Record the reviewer, date and outcome in the review record below.

## Architecture and requirements

- [ ] One company and one physical location scope accepted.
- [ ] More than 500 employees and multiple-kiosk scope accepted.
- [ ] Roles and permission expectations reviewed.
- [ ] Attendance, shift, correction and manual-fallback semantics reviewed.
- [ ] Context and container diagrams reviewed.
- [ ] Backend, frontend/kiosk and recognition boundaries reviewed.
- [ ] API versioning, Problem Details, idempotency and event ownership reviewed.
- [ ] Open decisions have owners and gates.

## Security and privacy

- [ ] Spoofing/presentation attacks covered.
- [ ] Stolen and copied kiosk credentials covered.
- [ ] Replay and duplicate-event risks covered.
- [ ] Insider misuse and unauthorized corrections covered.
- [ ] Kiosk, backend and recognition trust boundaries reviewed.
- [ ] Service/network/power outage and manual fallback covered.
- [ ] Raw frames are excluded from default retention.
- [ ] Kenyan lawful-basis assessment and DPIA decision recorded.
- [ ] Employee notice, alternative attendance and rights process reviewed.
- [ ] Retention, deletion, backup, access and transfer controls reviewed.

## Approval record

| Reviewer role | Reviewer | Outcome | Date | Evidence/link |
|---|---|---|---|---|
| Project sponsor |  | Pending |  |  |
| HR owner |  | Pending |  |  |
| IT/security owner |  | Pending |  |  |
| Privacy/legal representative |  | Pending |  |  |

## Production readiness prohibition

Issue #1 does not enable:

- live employee biometric enrollment;
- production recognition processing;
- kiosk hardware procurement;
- recognition-model selection;
- production deployment or collection of camera frames.
