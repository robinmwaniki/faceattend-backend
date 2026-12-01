# FaceAttend Backend

The backend is the authoritative application layer for FaceAttend, a kiosk-only employee attendance platform for one company operating multiple registered kiosks at one physical location.

## Technology

- Java 21
- Spring Boot 4.2.0
- Maven 3.9+
- Spring MVC, Jakarta Validation and Actuator
- PostgreSQL 17 and Flyway for versioned schema migrations.

## Architecture

FaceAttend uses a **modular monolith**. Business capabilities are separated into modules within one deployable backend:

- Identity and access control
- Employees and departments
- Kiosk fleet and device identity
- Attendance and corrections
- Biometric enrollment metadata and recognition integration
- Reporting, notifications and audit

The backend owns authorization, attendance policy, authoritative timestamps and attendance records. The recognition service cannot write attendance records.

See [the architecture baseline](docs/architecture/ARCHITECTURE.md) and [engineering standards](docs/engineering/ENGINEERING_STANDARDS.md).

## Local development

Requirements: JDK 21, Maven 3.9+ and Docker Compose.

Prepare the local environment file and start PostgreSQL:

~~~bash
cp .env.example .env
docker compose up -d postgres
docker compose ps
~~~

Edit .env and replace the placeholder database password before starting the container.
See [the database conventions](docs/database/DATABASE_CONVENTIONS.md) and
[the local development guide](docs/development/LOCAL_DEVELOPMENT.md) for Windows
PowerShell commands, connection settings, health checks, shutdown and local database reset.

Run the backend:

~~~bash
mvn clean verify
mvn spring-boot:run
~~~

The default profile is local. The application listens on port 8080 by default; override it with SERVER_PORT.

Health probes:

- GET /actuator/health
- GET /actuator/health/liveness
- GET /actuator/health/readiness

Every HTTP response includes a server-generated X-Correlation-ID. Health responses intentionally do not expose internal dependency details.

## Configuration profiles

- local: developer-friendly logging, safe error responses.
- test: quiet deterministic test configuration.
- prod: structured JSON logging and hardened error responses.

Secrets are supplied through environment variables or a managed secret store. Do not commit credentials, production data, employee records, camera captures or biometric templates.

## Branch workflow

- main: release branch.
- develop: integration branch.
- feature/issue-<number>-<description>: issue-scoped work; open a PR into develop.

Do not bypass failed checks. A missing check is not a passing check.
