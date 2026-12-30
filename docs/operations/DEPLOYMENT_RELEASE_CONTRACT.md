# Deployment and environment-promotion contract

## Status

This document defines the provider-neutral release contract for FaceAttend. It is **not a deployment workflow** and does not assert that test, staging or production environments have been provisioned.

The hosting provider, database provider, environment URLs, deployment identities, environment owners and release approvers have not yet been recorded. Provider-specific automation must not be added until those decisions are approved. In particular, a push or merge to `develop` must never implicitly deploy to production.

## Environment inventory — decisions required

Complete this inventory with the service owner before enabling deployment automation.

| Environment | Purpose | Hosting provider / service | Database | Public API URL | Owner | Promotion authority |
|---|---|---|---|---|---|---|
| Test | Automated integration and migration verification | TBD | Ephemeral or isolated test PostgreSQL | TBD | TBD | CI only; no production data |
| Staging | Release-candidate and deployed integration acceptance | TBD | Isolated non-production PostgreSQL | TBD | TBD | Named release approver |
| Production | Live attendance operations | TBD | Managed production PostgreSQL | TBD | TBD | Explicit company approval |

Do not copy production employee, attendance, camera or biometric data into test or staging. Use synthetic fixtures and separately managed credentials.

## Artifact and promotion rules

1. Build a release candidate once from an identified commit on the approved release path.
2. Record the source commit, immutable artifact digest, SBOM, build run and security-scan results.
3. Promote the **same artifact digest** from test to staging and then production. Do not rebuild from a mutable branch between environments.
4. The `develop` branch is an integration branch, not a production release trigger.
5. Production promotion requires a separately authorized, auditable approval. A passing CI run or merge is not production approval.
6. Deployment credentials must be environment-scoped, least-privilege and stored in the hosting provider's secret manager or GitHub environment secrets. Never place secrets in source, build artifacts, logs or issue comments.
7. Pin deployment actions and third-party build inputs to reviewed immutable versions or commit SHAs. Restrict workflow permissions to the minimum required.

## Required pre-deployment gates

A release candidate is blocked unless all applicable checks are evidenced:

- Java 21/Maven clean verification, formatting, unit and PostgreSQL integration tests pass.
- Dependency vulnerability scan, secret/misconfiguration scan and container/image scan (where applicable) have no unresolved release-blocking findings.
- SBOM is generated and retained with the release evidence.
- Configuration is validated without printing secret values; required production secrets are present in the target secret manager.
- Database migration review confirms forward compatibility with the currently running application and the rollback/roll-forward plan is documented.
- Backup freshness and restore readiness are confirmed before production schema changes.
- Staging smoke tests verify health/readiness, authentication, authorized API access, correlation IDs, and critical non-biometric workflows.
- Monitoring, alert routing, operational ownership and manual attendance fallback are confirmed.
- Privacy, security and biometric governance approvals are complete before any biometric capability is enabled.

A missing check or missing evidence is a failed gate, not an implicit approval.

## Migration and rollback policy

- Apply Liquibase migrations as a separately visible deployment step using a narrowly scoped migration identity.
- Prefer additive, backward-compatible expand/contract migrations. Do not combine destructive column/table removal with the first application rollout that stops using the old schema.
- Do not assume a database rollback is safe. For irreversible or data-transforming migrations, define and test a recovery or forward-fix procedure before release.
- Retain the previous known-good application artifact and its digest.
- If health checks or smoke tests fail, stop further promotion and roll back the application artifact when schema compatibility permits. Otherwise execute the approved forward-fix/recovery plan.
- Never restore or overwrite production data as an automatic deployment rollback.
- Record who authorized the action, source and target artifact digests, migration identifiers, timestamps, health results and outcome.

## Health checks and rollout behavior

The backend exposes health probes at:

- `GET /actuator/health`
- `GET /actuator/health/liveness`
- `GET /actuator/health/readiness`

The selected hosting platform must be configured to use the appropriate readiness/liveness probes and must not route traffic to an instance before it is ready. A successful process start alone is not sufficient. After deployment, run authenticated, non-destructive smoke tests against the target environment and verify logs/metrics without exposing credentials or personal/biometric data.

## Required release evidence

Create one release record per promotion containing:

| Evidence | Required value |
|---|---|
| Source commit | Full Git commit SHA |
| Artifact | Immutable image/package digest |
| SBOM | Artifact or retained report reference |
| CI and security | Workflow run URLs and conclusions |
| Environment | Test, staging or production |
| Migration | Liquibase change set identifiers and review |
| Backup | Backup reference, age and verification/restore evidence |
| Approval | Named approver and timestamp |
| Deployment | Provider deployment ID and timestamp |
| Validation | Health and smoke-test results |
| Rollback | Previous artifact digest and tested recovery plan |
| Outcome | Success, failed, rolled back or forward-fixed |

Do not put credentials, database connection strings, employee records or biometric payloads in the release record.

## Provider-specific implementation checklist

After the environment inventory is approved:

1. Select and document the hosting and PostgreSQL providers, service topology, network boundaries, domains/TLS termination and environment ownership.
2. Create isolated test and staging environments and validate secrets, database access, outbound SMTP (if enabled), TLS and monitoring.
3. Add a provider-specific workflow that deploys to test only from an explicitly approved trigger.
4. Add staging promotion using the same immutable artifact digest and an environment approval gate.
5. Add production promotion only after company approval, with protected environment reviewers and a manual release trigger.
6. Exercise failed deployment, health-check failure, migration failure, rollback/forward-fix and recovery procedures in non-production.
7. Run deployed backend-to-frontend/Electron integration acceptance against staging before any pilot.
8. Keep production biometric processing disabled until the model, licensing, privacy, security and physical-device gates have been signed off.

## Current implementation boundary

The repository currently provides build/test/security workflows and application health endpoints. This document does not provision infrastructure, configure a cloud provider, create deployment credentials, apply production migrations, enable SMTP, or deploy any environment.

The following decisions are still required before provider-specific automation can be implemented:

- Hosting provider and deployment service topology.
- PostgreSQL provider and environment separation.
- Test/staging/production URLs and domain/TLS ownership.
- Secret-management mechanism and deployment identities.
- Named environment owners and production approvers.
- Approved migration and rollback ownership.
- Monitoring/alerting destination and operational on-call owner.
