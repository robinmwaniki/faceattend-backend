# Account recovery and administrator security controls

F12 adds short-lived, single-use password recovery, forced session revocation and administrator unlock controls.

## Administrator-issued recovery tokens

Only a Super Admin can issue a recovery token:

- `POST /api/v1/admin/users/{userId}/recovery-tokens`
- The target account must be ACTIVE or LOCKED; DISABLED and PENDING accounts are not eligible.
- Tokens contain 256 bits of cryptographically secure random data, expire after 15 minutes and are stored only as SHA-256 token hashes.
- Issuance is limited to three tokens per target account per rolling hour. Account row locking serializes concurrent issuance, and each new issuance invalidates any previously unconsumed token for that account.
- The raw token is returned once to the authenticated Super Admin. It must be delivered to the employee through an approved secure out-of-band channel. Do not copy it into email logs, tickets, chat history or application logs.
- An approved email/SMS delivery provider has not been selected. Do not add an unapproved delivery integration or log raw tokens as a workaround.

## Password reset

- `POST /api/v1/auth/password-reset` is the only unauthenticated recovery operation.
- The request requires a 256-bit recovery token and a new password of at least 12 characters.
- Token lookup is by hash; the row is locked, expiry is checked, and consumption is conditional on the token still being unused and unexpired.
- Token consumption, password update, lockout-counter reset, session revocation and audit append occur in one transaction.
- Replaying, expiring or reusing a token returns the same generic `401` response.
- Password reset does not silently reactivate an administratively LOCKED account. A Super Admin must explicitly unlock it after recovery.

## Administrator controls

- `POST /api/v1/admin/users/{userId}/sessions/revoke` revokes every active session for the account and returns the number revoked.
- `POST /api/v1/admin/users/{userId}/unlock` changes an administratively LOCKED account to ACTIVE and clears temporary lockout fields.
- Both operations are Super Admin-only and append audit events in the same transaction.

## Security and operational boundaries

- Recovery tokens and bearer sessions are never logged or returned after issuance.
- Token hashes are stored at rest; raw token values exist only in the one-time issuance response and reset request.
- Recovery issuance is rate-limited per account. Production ingress must additionally enforce IP/network rate limits and request-size limits on the public password-reset endpoint.
- The current design uses administrator-mediated token delivery until a delivery provider and its privacy/security controls are approved.
- All persisted timestamps are UTC instants. The user-facing business timezone remains `Africa/Nairobi`.
