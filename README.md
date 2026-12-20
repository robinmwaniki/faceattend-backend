# FaceAttend Backend

The backend is the authoritative application layer for FaceAttend, a kiosk-only employee attendance platform for one company operating multiple registered kiosks at one physical location.

## Technology

- Java 21
- Spring Boot 4.2.0
- Maven 3.9+
- Spring MVC, Jakarta Validation and Actuator
- PostgreSQL 17 and Liquibase for versioned schema migrations.

## Architecture

FaceAttend uses a modular monolith. Business capabilities are separated into modules:
identity and access control; employees and departments; kiosk fleet and device identity;
attendance and corrections; biometric enrollment metadata and recognition integration;
reporting, notifications and audit.

The backend owns authorization, attendance policy, authoritative timestamps and attendance
records. The recognition service cannot write attendance records.

### System context

```mermaid
flowchart LR
    HR[HR and managers] --> WEB[React web UI]
    EMP[Employee] --> KIOSK[Registered attendance kiosk]
    CAMERA[Camera] --> KIOSK
    WEB -->|HTTPS + staff authentication| API[Spring Boot modular monolith]
    KIOSK -->|HTTPS + device identity| API
    API -->|Authenticated internal request| REC[Python recognition service]
    REC -->|Bounded verification assertion| API
    API --> DB[(PostgreSQL)]
    API --> AUDIT[Audit events]
```

The recognition service returns a bounded result only; it does not create attendance records. Kiosk
identity and employee verification are separate checks. The full architecture baseline documents
the trust boundaries, replay protections and unresolved transport decisions.

See [the architecture baseline](docs/architecture/ARCHITECTURE.md) and
[engineering standards](docs/engineering/ENGINEERING_STANDARDS.md).

The [OpenAPI specification](docs/api/openapi.yaml) describes the HTTP endpoints
currently implemented by the backend. Kiosk registration and lifecycle behavior
is documented in [the kiosk registration API guide](docs/api/KIOSK_REGISTRATION.md).

Issue #1 specification documents:

- [Implementation requirements](docs/architecture/REQUIREMENTS.md)
- [Threat model](docs/architecture/THREAT_MODEL.md)
- [Open decision log](docs/architecture/DECISION_LOG.md)
- [Stakeholder review checklist](docs/architecture/REVIEW_CHECKLIST.md)

The backend API baseline is maintained in [OpenAPI 3.1](docs/api/openapi.yaml).

## Local development

Requirements: JDK 21, Maven 3.9+ and Docker Compose.

~~~bash
cp .env.example .env
docker compose up -d postgres
docker compose ps
~~~

Replace the placeholder database password in .env before starting the container. See
[database conventions](docs/database/DATABASE_CONVENTIONS.md) and
[local development](docs/development/LOCAL_DEVELOPMENT.md) for connection settings,
migration behavior, health checks and reset safety.

Run the backend:

~~~bash
mvn clean verify
mvn spring-boot:run
~~~

The default profile is local. The application listens on port 8080 by default; override
it with SERVER_PORT.

Health probes: GET /actuator/health, /actuator/health/liveness and /actuator/health/readiness.
Every HTTP response includes a server-generated X-Correlation-ID.

## Configuration profiles

- local: developer-friendly logging, safe error responses.
- test: quiet deterministic test configuration.
- prod: structured JSON logging and hardened error responses.

Secrets are supplied through environment variables or a managed secret store. Never
commit credentials, production data, employee records, camera captures or biometric templates.

## Branch workflow

- main: release branch.
- develop: integration branch.
- feature/issue-<number>-<description>: issue-scoped work; open a PR into develop.

Do not bypass failed checks. A missing check is not a passing check.

CI jobs, dependency vulnerability scanning, SBOM artifacts and recommended GitHub rulesets are documented in [branch protection and CI policy](docs/engineering/BRANCH_PROTECTION.md) and [dependency management](docs/engineering/DEPENDENCY_MANAGEMENT.md).

Attendance challenge and immutable event ingestion are documented in [the attendance event API guide](docs/api/ATTENDANCE_EVENT_API.md).

Email notification delivery uses the transactional SMTP outbox documented in [NOTIFICATIONS.md](docs/NOTIFICATIONS.md).

Kiosk heartbeat authentication, freshness and failure behavior are documented in [KIOSK_HEARTBEAT.md](docs/api/KIOSK_HEARTBEAT.md).

Cross-service API, authentication, correlation, idempotency and retry rules are documented in [INTEGRATION_GUIDE.md](docs/api/INTEGRATION_GUIDE.md).

Shift schedules, effective-dated assignments, overnight windows and company/department holidays are documented in [SHIFT_SCHEDULES.md](docs/api/SHIFT_SCHEDULES.md).
