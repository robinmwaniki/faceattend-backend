# Structured logging and correlation

## Backend log format

The production profile emits Elastic Common Schema (ECS) structured JSON to standard output. The local profile uses a human-readable console pattern that includes the correlation identifier. Other deployment profiles must explicitly select a supported structured encoder before centralized ingestion. Production records carry the standard timestamp, severity, logger, thread, message and exception fields provided by Spring Boot's structured logging encoder. The request filter adds the validated `correlationId` MDC field and returns the same value in `X-Correlation-ID`.

The correlation identifier is not an authentication credential. Client-supplied values are accepted only when they match the bounded safe-character expression; missing or invalid values are replaced with a server-generated UUID. The filter restores the previous MDC value in a `finally` block, including when downstream processing fails.

## Sensitive-data policy

Application logs must not contain:
- Passwords, access/refresh tokens, authorization headers, SMTP credentials, signing keys or database connection strings.
- Camera frames, face images, biometric templates, embeddings, model inputs/outputs or biometric matching scores.
- Unnecessary employee personal data, attendance payloads, or unrestricted request/response bodies.

Log stable internal identifiers only when operationally necessary. Prefer event type, outcome, correlation ID and a non-sensitive resource identifier. Exception messages from third-party libraries must be reviewed before being forwarded to centralized log storage.

## Collection, access and retention

The application writes to stdout; the deployment platform or log collector is responsible for transport, encryption at rest/in transit, access control, retention, deletion and alert routing. Those platform controls are not provisioned by this repository and must be verified per environment before production use.

Operational access should be limited to named support/security roles, protected by the hosting provider's SSO/MFA and audited. Do not grant broad developer or kiosk access to centralized logs. The service does not expose a public log-search endpoint.

Retention must be approved against the organization's legal, employment and privacy obligations. Configure a documented retention period and deletion policy in the log platform; do not assume the application controls provider retention.

## Cross-service correlation

Propagate `X-Correlation-ID` unchanged on trusted backend-to-recognition or other service-to-service calls. A receiving service must validate the value using the same bounded character policy, create a new identifier when invalid/missing, attach it to its structured logs and return it in its response. Do not use a correlation ID as proof of identity or authorization.

The backend request filter and its unit tests cover generation, validation, response propagation, MDC visibility and cleanup after exceptions. End-to-end trace propagation across deployed services, centralized collection, access controls, retention and alert delivery require environment-level integration and remain outstanding acceptance work.

## Operational validation

Before enabling centralized collection:
1. Confirm JSON parsing and field extraction in the target collector.
2. Send requests with valid, missing, overlong and invalid correlation IDs; verify response/log values.
3. Force an application exception and confirm MDC does not leak into the next request.
4. Search logs for the prohibited sensitive fields and inspect representative exception records.
5. Verify role-based access, audit trail, encryption, retention and deletion in the provider console.
6. Run a controlled outage and confirm alerts reach the on-call owner.

Record environment, date, operator, evidence link and remediation for each drill. No production drill or provider configuration is claimed by this repository change.
