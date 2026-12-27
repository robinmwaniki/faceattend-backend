# FaceAttend monitoring and alerting runbook

## Current in-repository signals

### Backend
- Spring Boot Actuator exposes `/actuator/health`, liveness/readiness probe paths, `/actuator/info`, `/actuator/metrics` and `/actuator/prometheus`.
- The Prometheus registry exports JVM and Spring/Micrometer metrics in scrape format. Both the metrics inspection endpoints and Prometheus scrape endpoint require `ROLE_SUPER_ADMIN`; unauthenticated and employee requests are denied.
- Health details are hidden. Metrics endpoints require `ROLE_SUPER_ADMIN`; health probe endpoints are intentionally limited to status.
- Spring Boot's datasource health contributor reports PostgreSQL connectivity through the health endpoint.
- Micrometer registers `faceattend.kiosks.active` and `faceattend.kiosks.stale`. A kiosk is stale when it is ACTIVE and has no heartbeat in the last five minutes.
- Kiosk heartbeat updates are authenticated and the server owns the timestamp. Suspended/revoked kiosks cannot heartbeat.

### Recognition service
- `GET /health/live` reports process liveness.
- `GET /health/ready` reports service readiness and explicitly reports recognition as disabled pending model approval.
- The recognition service currently has no model inference endpoint. A healthy process must not be interpreted as an approved or available biometric model.

### Data and notifications
- PostgreSQL is the authoritative persistence layer. Database availability is reflected by backend health.
- SMTP delivery is asynchronous through the backend notification outbox. Retry and terminal failure state are recorded in the outbox; raw credentials and biometric payloads must never be copied into metrics or alert labels.

## Alert catalogue (proposed; thresholds require operational-owner approval)

| Signal | Suggested trigger | Severity | First response |
|---|---|---|---|
| Backend liveness | Two consecutive failed probes over 1 minute | Critical | Check deployment status, process logs and recent release; roll back only through the approved release procedure. |
| Backend readiness / PostgreSQL | Readiness DOWN or datasource health DOWN for 2 minutes | Critical | Check database availability, connection pool saturation and migration status. Do not restart repeatedly against an unhealthy database. |
| Recognition liveness | Two consecutive failed `/health/live` probes over 1 minute | High | Check process health and deployment logs. Keep recognition disabled; do not enable inference as a recovery shortcut. |
| Active kiosk stale | `faceattend.kiosks.stale > 0` for 5 minutes | High | Identify affected kiosk through the admin fleet view, check network/power and approved replacement/manual fallback. |
| SMTP outbox failures | Repeated terminal failures or growing retry backlog | High | Check SMTP connectivity, credentials rotation and provider status; preserve queued messages and do not expose message payloads. |
| HTTP server errors | Sustained 5xx ratio above 5% for 5 minutes | High | Correlate request IDs, inspect deployment and dependency health, and use the incident runbook. |

These are proposed thresholds, not active alert rules. The repository now provides the Prometheus registry and a protected scrape endpoint, but does not provision an external metrics collector, Alertmanager, paging route or on-call schedule. A production scraper needs a least-privilege authenticated integration; the current endpoint intentionally does not expose metrics anonymously. The protected Actuator metrics endpoint is for authorized operational inspection; it is not evidence that external scraping or alert delivery is configured.

## Safe operational response

1. Confirm the alert using the service health endpoint and deployment provider status.
2. Capture the UTC incident start, environment, release identifier and correlation IDs. Do not copy tokens, SMTP secrets, employee personal data, face images, embeddings, templates or recognition scores into incident notes.
3. Check dependency health before restarting or rolling back. Preserve database state and notification outbox rows.
4. For a kiosk outage, disable attendance on that device and direct employees to the organization-approved manual attendance fallback. Never ask employees to use personal devices for biometric check-in.
5. Keep recognition inference disabled unless separate model, privacy, security, licensing, bias and performance approval is recorded.
6. Record actions, owner role, evidence links, customer impact, recovery time and follow-up work.

## Access and privacy

- Health probes reveal status only; detailed metrics require Super Admin authorization.
- External monitoring should use a private network path, least-privilege scrape identity, secret-manager-backed credentials, TLS and audited access. Do not expose Actuator details publicly.
- Alert labels should contain service, environment, severity and non-sensitive resource identifiers only.
- Metrics and logs must never include authentication secrets, challenge tokens, SMTP credentials, raw attendance payloads, images, embeddings or biometric matching values.

## Validation record

The backend and recognition health endpoints, backend datasource health contributor and kiosk stale-heartbeat gauge are implemented and covered by repository tests. No production outage simulation, alert-delivery test, external collector setup or paging drill is claimed here.

Before closing the monitoring issue, the operational owner must:
- Approve alert thresholds and assign service/database/kiosk/SMTP on-call ownership.
- Configure the selected metrics collector and alert receiver in each environment.
- Verify access controls, TLS, retention and secret rotation.
- Run controlled backend, database, recognition-process, kiosk-heartbeat and SMTP failure drills.
- Attach dated evidence and remediation outcomes to the issue.
