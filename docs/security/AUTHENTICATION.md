# Staff authentication and session lifecycle

## Endpoints

- `POST /api/v1/auth/login` — accepts `username` and `password`; returns a 15-minute opaque bearer token, account ID, username and assigned role codes.
- `POST /api/v1/auth/refresh` — accepts the current token in a JSON `token` field, revokes it and issues a replacement. Refresh is single-use; replay is rejected.
- `GET /api/v1/auth/me` — returns the authenticated account and role codes.
- `DELETE /api/v1/auth/logout` — revokes the bearer token. Repeated logout is harmless.

## Credential and token handling

- Password verification uses BCrypt with work factor 12. Provisioning and password-change flows must use the same `PasswordEncoder`; no public registration endpoint is provided.
- Session tokens are 256-bit cryptographically random opaque values. Only SHA-256 token verifiers are persisted in `user_session`; raw tokens are returned once.
- Sessions expire after 15 minutes, are checked against PostgreSQL on every request, and are revocable immediately.
- The application is stateless at the HTTP session layer. The database session table is the revocation authority.
- Login normalizes usernames with trim + lowercase using `Locale.ROOT`. Unknown accounts receive the same generic authentication error as invalid credentials.
- Five consecutive incorrect password attempts lock the account for 15 minutes. The counter is updated transactionally; the account becomes eligible to unlock on a subsequent login attempt after the lock window. An administrator recovery process is still required for disabled/pending accounts.\n- Successful login, failed/locked login, successful refresh, failed refresh, and successful logout append structured events to the tamper-evident audit chain. Unknown-account and invalid-token failures use a null actor; no username, password, raw token, IP address, or request body is stored.
- Failed-login throttling is account-based in this increment. Add edge/WAF or distributed IP-based throttling before internet exposure.

## Authorization

The bearer filter resolves the active account and role grants from the database for each request. Spring Security protects all routes except health/info and the login/refresh endpoints. Controllers and application services must add explicit role and department-scope checks as protected business endpoints are introduced; role names supplied by clients are never trusted.

## Security boundaries and limitations

- This is staff-account authentication, not kiosk/device authentication. Kiosk credentials and device registration are a separate trust domain and must not reuse staff sessions.
- No employee self-registration, password reset, MFA, account provisioning, kiosk authentication, or live biometric processing is introduced here.
- Do not place bearer tokens in URLs, browser local storage, logs, analytics or error reports. A production browser deployment should use a same-site, secure, HttpOnly cookie or a reviewed in-memory token strategy with CSRF/CORS policy explicitly configured.
- HTTPS is mandatory outside local development. Configure a managed secret store and rotate database credentials.
- Before production, add a tested administrator bootstrap/provisioning process, IP/distributed rate limiting, and operational alerting for lockouts. IP-based throttling must be enforced at a trusted ingress/WAF or shared distributed limiter, not a per-instance in-memory counter.

## Example

```http
POST /api/v1/auth/login
Content-Type: application/json

{"username":"admin","password":"<provisioned-password>"}
```

Use the returned token as `Authorization: Bearer <token>` for `/api/v1/auth/me` and logout. Refresh with the token in the request body, then discard the old token immediately.
