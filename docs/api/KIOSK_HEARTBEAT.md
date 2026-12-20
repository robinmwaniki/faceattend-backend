# Kiosk heartbeat and health monitoring

## Endpoint

`POST /api/v1/kiosk/heartbeat`

The endpoint is reserved for registered kiosk devices. It requires all five kiosk authentication headers:

- `X-Kiosk-Device-ID`
- `X-Kiosk-Credential-ID`
- `X-Kiosk-Secret`
- `X-Kiosk-Timestamp`
- `X-Kiosk-Nonce`

The authentication filter derives the kiosk identity from the active registered kiosk and credential. Timestamps must be within five minutes of server time; the nonce must be a UUID and can be used only once for that kiosk. Suspended, revoked, pending or otherwise inactive kiosks are rejected. The request body cannot supply a kiosk ID or employee identity.

## Request and response

The optional request body may contain `softwareVersion`. It is limited to 100 ASCII letters, digits, dots, underscores, plus signs and hyphens. Empty or omitted values leave the previously reported version unchanged. Control characters, whitespace and arbitrary metadata are rejected.

The backend assigns `lastSeenAt` using its own UTC clock and returns the authenticated kiosk ID and persisted software version. A heartbeat does not change kiosk lifecycle status and does not create an attendance event.

## Staleness

Fleet responses flag a kiosk as stale when it has no heartbeat or its last heartbeat is older than five minutes. Staleness is a monitoring signal; it does not itself revoke credentials or change kiosk status. A suspended or revoked kiosk cannot restore itself by sending a heartbeat; an authorized administrator must perform the lifecycle transition.

## Failure behavior

- Missing or malformed authentication headers, invalid timestamps, replayed nonces, inactive kiosks and invalid credentials return `401`.
- Invalid software-version metadata returns `400` and does not update `last_seen_at`.
- Database failures fail the request; the kiosk should retry with a fresh timestamp and nonce.
- Heartbeat requests do not include credentials, recognition results, images, embeddings or other biometric data in the body.
- The backend does not log the kiosk secret or raw authentication headers.

Persisted timestamps are UTC. Administrative interfaces present timestamps in the configured business timezone (Africa/Nairobi).
