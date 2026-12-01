# FaceAttend Backend

The backend is the authoritative application layer for FaceAttend, a kiosk-only employee attendance platform for one company operating multiple registered kiosks at one physical location.

## Planned stack

- Java 21
- Spring Boot
- PostgreSQL
- Flyway database migrations
- REST API
- Docker for local development

## Responsibilities

- Authentication and backend-enforced role-based access control
- Employee, department, shift and attendance management
- Kiosk registration, authentication, health and revocation
- Integration with the separate recognition service
- Audit logging, reporting and operational health endpoints

## Security principles

- Only active, registered kiosks may submit attendance events.
- The backend is the source of truth for attendance timestamps and policy decisions.
- Biometric templates and credentials must never be stored in plaintext.
- Attendance events are auditable; corrections use a separate approval workflow.
- Personal devices are not permitted to clock attendance.

## Repository status

Foundation work has not started. Architecture decisions, API contracts, data protection requirements and CI gates must be documented and reviewed before feature implementation.

## Development

The `develop` branch is the integration branch. `main` is the production/release branch. Feature branches should reference a GitHub issue and target `develop`.

Do not commit secrets, real employee data, biometric samples or production credentials.
