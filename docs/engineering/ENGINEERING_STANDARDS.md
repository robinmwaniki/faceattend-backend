# Backend Engineering Standards

## Runtime and build
- Java 21 is the project toolchain; Maven 3.9 or newer is required.
- Spring Boot 4.2.0 is pinned through the Maven parent. It supports Java 21. Review supported patch releases as part of dependency maintenance.
- Run `mvn clean verify` for the complete local verification lifecycle.
- Run `mvn spotless:apply` to format Java sources and `mvn spotless:check` to verify formatting.

## Modular monolith
- Keep business capabilities under `com.faceattend.modules`.
- Current module boundaries: identity, employees, kiosks, attendance, biometrics, reporting, notifications and audit.
- A module owns its domain model and application use cases. Controllers are transport adapters; they must not contain domain rules.
- Cross-module calls use explicit application-facing interfaces. Do not reach into another module's persistence implementation.
- Do not introduce microservices or shared database ownership for individual modules without an approved architecture change.

## API conventions
- Version public REST routes under `/api/v1`.
- Use request/response DTOs at the API boundary; never serialize persistence entities directly.
- Validate untrusted input at the boundary using Jakarta Bean Validation.
- Use RFC 9457 Problem Details for errors. Do not return stack traces, SQL details, secrets or biometric data.
- Use stable error types and safe, actionable messages.
- Generate a server-side `X-Correlation-ID` for every request. It is included in logs and
  returned in the response; caller-supplied values are not trusted.
- Store instants in UTC; convert to `Africa/Nairobi` only for business rules and presentation.

## Configuration and security
- Keep environment-specific configuration in Spring profiles: local, test and prod.
- Inject secrets through environment variables or a managed secret store. Never commit credentials or real employee/biometric data.
- Local/test defaults must not silently connect to production infrastructure.
- Health endpoints expose only safe status information. Liveness indicates process health; readiness indicates ability to serve traffic.
- Do not log request bodies, raw images, face embeddings, tokens or credentials.

## Testing
- Unit tests cover domain behavior and validation.
- Integration tests cover Spring wiring, HTTP contracts and persistence boundaries.
- Security tests cover denied access, malformed input, replay and duplicate requests as features are introduced.
- Tests must be deterministic and must not call production services.
- Every pull request targets `develop`, references an issue and includes verification evidence.

## Change control
- Feature branches use `feature/issue-<number>-<short-description>`.
- Do not rewrite migrations after they have been applied in shared environments.
- Do not bypass failed required checks. A missing check is not a passing check.
- Changes to biometric processing, retention, attendance policy or trust boundaries require architecture and privacy review.
