# Claude Code Instructions — FaceAttend Backend

## Project role

This repository contains the authoritative backend for FaceAttend: a kiosk-only employee attendance platform for one company, one physical location, 500+ employees, and multiple registered kiosks.

The backend is the system of record. It owns identity, authorization, kiosk authentication, attendance policy, authoritative timestamps, attendance records, corrections, audit history, and reporting. Keep the architecture a modular monolith unless an approved architecture decision explicitly changes it.

Before substantial work, read:
- `README.md`
- `docs/architecture/ARCHITECTURE.md`
- `docs/engineering/ENGINEERING_STANDARDS.md`
- Relevant database, security, development, and branch-protection documents under `docs/`

## Technology and commands

- Java 21 (Maven Enforcer requires Java 21)
- Spring Boot 4.2.0
- Maven 3.9+
- PostgreSQL 17
- Liquibase for all schema migrations
- JUnit / Spring test support / Testcontainers
- Spotless with Google Java Format

Run the same core verification used by CI:

```bash
mvn --batch-mode --no-transfer-progress --color=never clean verify
```

Run the application locally:

```bash
cp .env.example .env
docker compose up -d postgres
mvn spring-boot:run
```

Do not claim a test, migration, or build passed unless you actually ran it or verified the corresponding CI result.

## Architecture and implementation rules

- Preserve module boundaries and keep controllers thin; put business rules in application/domain services.
- Validate all external input at API boundaries. Return the established Problem Details error format and preserve correlation IDs.
- Treat the backend as the final authority. Never trust a frontend-supplied identity, timestamp, kiosk status, liveness claim, or `faceMatched=true`.
- Authenticate every registered kiosk independently. Reject revoked, inactive, unknown, or improperly authenticated devices.
- Recognition evidence must be authenticated, short-lived, bound to the originating kiosk/request/challenge, and checked for expiry before it can influence attendance decisions.
- Use database constraints, transactions, and idempotency controls to prevent duplicate attendance events and concurrency errors.
- Attendance events are immutable. Corrections must be separate, authorized, reasoned, and auditable.
- Store instants in UTC; apply `Africa/Nairobi` for business-calendar and display rules.
- Enforce authorization on the server for every protected operation. Do not rely on UI visibility or role names supplied by a client.
- Keep sensitive values out of logs, exceptions, fixtures, and test output.

## Liquibase rules

- Liquibase is the sole schema migration mechanism. Do not reintroduce Flyway or create a second migration path.
- Add forward-only, reviewed changesets to the master changelog using the existing project structure and naming conventions.
- Every new changeset must use `author="robin"`.
- Include a safe rollback where meaningful; do not write rollback logic that risks deleting production data.
- Never edit an already-applied changeset. Add a new changeset to correct an existing schema.
- Test migrations against PostgreSQL using the existing integration-test approach, not only an in-memory substitute.
- Do not put real employee, attendance, kiosk, or biometric data in migration fixtures.

## Security, privacy, and biometrics

- Never store kiosk secrets in source code, application defaults, frontend bundles, or committed configuration.
- Do not log passwords, tokens, raw camera frames, face embeddings/templates, or biometric payloads.
- Minimize biometric data collection and retention. Do not add raw image or template persistence without an explicit approved requirement and privacy review.
- Treat Kenyan Data Protection Act / ODPC obligations, a DPIA, lawful-basis assessment, transparency, retention/deletion, alternative attendance arrangements, and processor/hosting review as production gates.
- Do not enable live biometric enrollment or production attendance processing merely because an endpoint or integration exists.
- Recognition service must never write attendance records or bypass backend policy.

## Engineering workflow

- `main` is the release branch; `develop` is the integration branch.
- Create issue-scoped branches such as `feature/issue-<number>-<description>` from `develop`.
- Open pull requests into `develop`; keep changes focused and include tests and documentation where behavior changes.
- Do not commit directly to `main` or `develop`, force-push shared branches, or bypass required checks.
- Run formatting, tests, migration tests, and dependency/security checks relevant to the change.
- Review the complete diff for accidental secrets, unrelated edits, generated files, and destructive SQL.
- A missing CI check is not a passing check. Do not merge with failing or pending required checks.
- Update docs and configuration examples whenever behavior or setup changes.

## Scope discipline

Do not invent product requirements, select kiosk hardware, choose a biometric model, or relax security/privacy controls without an approved issue or architecture decision. If a requirement is ambiguous or conflicts with these boundaries, stop and ask for clarification rather than guessing.
