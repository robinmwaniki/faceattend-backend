# Encrypted PostgreSQL backup procedure

## Scope and deployment boundary

The repository does not declare a production database provider, durable backup destination, retention policy, RPO/RTO, or operational owner. This implementation supplies a tested local backup primitive; it does **not** provision a schedule, cloud bucket, off-site copy, provider snapshot, alert route, or production backup service.

Do not close issue #54 or claim production backup readiness until the deployment owner selects and provisions an encrypted, access-controlled destination and schedule, records retention/region/account separation, and proves that the backup is retrievable by an authorized recovery operator.

## Requirements

- PostgreSQL client utilities providing `pg_dump`.
- `age` for public-key encryption.
- `sha256sum`.
- A database role with only the read privileges required for a consistent logical dump.
- An age public recipient. Keep its matching private identity in the approved secret manager; never put the private identity in this repository, CI logs, or the backup host.
- A destination directory on an encrypted, access-controlled volume with sufficient capacity. For production, use an approved off-host object-storage or managed-backup destination; do not rely on a workstation or this repository.

## Run

Set these environment variables through the host's secret manager/runtime configuration:

- `DATABASE_URL`: PostgreSQL connection URI for the intended database.
- `BACKUP_AGE_RECIPIENT`: public age recipient used to encrypt the dump.
- `BACKUP_OUTPUT_DIR`: destination directory (defaults to `./backups`).

Then run:

```bash
bash scripts/backup-postgres.sh
```

The script creates a PostgreSQL custom-format dump in a mode-0700 temporary directory, encrypts it before publication, writes a SHA-256 checksum for the encrypted artifact, and removes temporary plaintext on success or failure. The destination directory and final artifacts are restricted to the invoking account. The script does not print connection strings or key material.

Do not upload an unencrypted dump or place a database URL in command-line arguments, workflow YAML, issue comments, or shell history. Supply secrets as protected environment variables from the runtime secret manager.

## Scheduling and durable storage

The deployment owner must configure the script in the selected production scheduler (managed backup service, protected host scheduler, or approved CI runner) and copy the resulting encrypted artifact and checksum to the organization's approved durable destination. Configure immutable/versioned retention and a separate failure alert route. Ensure the backup identity can write but cannot delete prior retained backups; recovery identity access should be separately controlled and audited.

No GitHub Actions artifact is used as a production backup destination. CI runs only synthetic tests for the script. Do not add production credentials to GitHub Actions merely to make this test pass.

## Integrity and restore

1. Retrieve the encrypted artifact and checksum from the approved destination using an authorized recovery identity.
2. Verify the checksum before decryption.
3. Decrypt with the separately controlled age private identity into a protected, isolated recovery workspace.
4. Restore into an isolated PostgreSQL instance using `pg_restore`; never overwrite production as an untested first step.
5. Apply the current application's Liquibase migration policy and verify schema compatibility.
6. Validate critical constraints and relations, immutable attendance-event history, kiosk credential state, audit continuity, and notification outbox idempotency.
7. Record backup identifier, age, measured restore duration, validation outcomes, operator, approver, and remediation actions. Never attach database dumps or secret material to tickets.

See [the disaster recovery runbook](DISASTER_RECOVERY.md) for incident authority, recovery approval and reconciliation steps.

## Required production evidence

- Approved RPO/RTO, schedule, retention, encryption-key custody and storage region/account.
- Successful scheduled backup and failure-alert drill.
- Evidence of off-host retrieval and checksum verification.
- Isolated restore drill with measured data-loss window and recovery time.
- Least-privilege access review and documented owner/on-call route.

Until those items are completed, this is a tested backup utility only—not evidence that production data is being backed up.
