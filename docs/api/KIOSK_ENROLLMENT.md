# One-time Windows kiosk enrollment

## Security boundary

The installed, signed Windows Electron application is the kiosk credential owner. Its Electron main process performs enrollment redemption and subsequent kiosk-authenticated requests. The React renderer must never receive the long-lived kiosk credential, its digest, or authenticated kiosk headers. After redemption, the main process persists the credential only through Windows DPAPI-backed Electron `safeStorage`; it must fail closed when protected storage is unavailable.

The enrollment authorization is a separate, short-lived bearer capability. It is high entropy (32 random bytes, URL-safe base64), bound to one pending kiosk and device identifier, valid for five minutes, and usable once. The backend stores only its SHA-256 digest. An administrator-facing workflow may display the one-time authorization, but it must not receive the long-lived kiosk credential. The desktop main process sends the authorization directly to the backend over TLS and receives the kiosk credential in that same main-process request.

## API

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations` | Super Admin creates a five-minute, one-use authorization for a pending kiosk |
| POST | `/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations/{authorizationId}/revoke` | Super Admin revokes an unused authorization |
| POST | `/api/v1/kiosk/enrollment/{kioskId}/redeem` | Electron main process redeems authorization and receives the credential |

The initiation response contains `authorizationId`, `kioskId`, the one-time `authorization`, and `expiresAt`. It never contains a kiosk credential. Redemption accepts only `deviceId` and `authorization`; the backend verifies that both match the same pending registered kiosk. A successful response contains the new `credentialId`, the raw credential secret once, and `issuedAt`. This endpoint is not an administrator browser endpoint: it is a device enrollment exchange and the client must be the Electron main process.

## Abuse resistance and failure behavior

- Initiation and revocation require an authenticated Super Admin. HR Manager, employee and unauthenticated callers are denied.
- Starting a new enrollment revokes any earlier unused authorization for that kiosk.
- Redemption locks the authorization and kiosk rows in one database transaction. Concurrent redemptions serialize; only one can create a credential.
- Expired, replayed, revoked, malformed, wrong-device, non-pending, suspended or revoked kiosk attempts fail closed with a generic 401 response. Error bodies do not echo submitted authorization values.
- Five failed attempts against an active authorization revoke it. An administrator must issue a new authorization to retry.
- Authorization and credential values are never written to audit records. Audit events record issuance, revocation, successful redemption and denied redemption with kiosk identity only.
- The backend stores SHA-256 digests, not raw authorization or credential values. The authorization is generated from 256 bits of cryptographic randomness.
- The production ingress must require HTTPS/TLS for every enrollment request. The backend must only trust forwarded transport headers from explicitly trusted proxies.
- Apply an ingress/API-gateway rate limit to enrollment initiation and redemption, with per-IP and per-kiosk controls. The application-level five-attempt authorization lock is an additional control, not a substitute for edge rate limiting. No gateway or limit value is assumed by this code change.

## Device ownership, revocation and recovery

The registered kiosk row binds the authorization to the normalized device identifier and kiosk UUID. A kiosk must remain PENDING until enrollment succeeds and a Super Admin explicitly activates it. The activation endpoint independently verifies that the kiosk has an active credential; an administrator cannot activate a merely registered but unenrolled kiosk. If a device is lost or suspected compromised, suspend or revoke the kiosk and revoke active credentials before replacement. A fresh authorization revokes older unused authorizations. A used, expired or revoked authorization cannot be recovered or reissued; issue a new authorization. Credential rotation and kiosk revocation remain audited lifecycle operations.

## Compatibility and release gates

The legacy administrator browser credential issue/rotate routes are disabled and return HTTP 410 Gone. Their raw-secret issuance service methods have been removed. The administrator UI must use the one-time enrollment authorization workflow; it must not display or store a long-lived kiosk credential. Credential metadata listing and audited revocation remain separate administrative operations.

The frontend Electron main/preload client redeems the authorization and persists the returned credential through Windows DPAPI-backed Electron `safeStorage`; the renderer receives only non-secret enrollment metadata after redemption. Frontend PR #65 adds main-process session verification and heartbeat, PR #66 connects the trusted status bridge to the kiosk landing route, and PR #67 adds the Super Admin authorization issuance/revocation UI and Windows desktop setup form. These source changes are merged into the frontend `develop` branch. Backend PR #184 additionally enforces that a pending kiosk cannot be activated until an active credential exists. These merged source changes are not evidence of a released or production deployment. This work does not enable camera capture, biometric processing, recognition inference, attendance submission, installer signing or automatic kiosk activation.

Before production use, complete signed installer/update verification, ingress TLS and API-gateway rate-limit configuration, independent threat-model/security review, physical Windows/DPAPI device tests, credential compromise/recovery drill, deployed cross-repository API/E2E validation, and operator acceptance. The kiosk remains unavailable for attendance until all required release and device acceptance gates are signed off.
