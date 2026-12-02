# Local development environment

This setup provides a private, persistent PostgreSQL 17 instance for local development.
It contains no production employee records, camera captures or biometric templates.

## Prerequisites

- Docker Engine with Compose, or Docker Desktop with Compose.
- JDK 21.
- Maven 3.9 or newer.

## First-time setup

~~~powershell
Copy-Item .env.example .env
~~~

Edit .env and replace POSTGRES_PASSWORD with a strong, unique local-only value. Never
commit .env. Start PostgreSQL:

~~~bash
docker compose up -d postgres
docker compose ps
docker compose logs -f postgres
~~~

Wait until the service reports healthy. The port is bound to loopback only.

## Backend connection

Set DB_URL, DB_USERNAME and DB_PASSWORD in the shell running Java. Docker Compose reads
.env for the database container but does not automatically export those values to your
host shell. Example for PowerShell:

~~~powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/faceattend"
$env:DB_USERNAME = "faceattend_local"
$env:DB_PASSWORD = "<the password set in .env>"
mvn spring-boot:run
~~~

For Bash:

~~~bash
export DB_URL=jdbc:postgresql://localhost:5432/faceattend
export DB_USERNAME=faceattend_local
export DB_PASSWORD='<the password set in .env>'
mvn spring-boot:run
~~~

On startup Liquibase applies src/main/resources/db/changelog/db.changelog-master.xml.
Executed changesets are recorded in DATABASECHANGELOG; DATABASECHANGELOGLOCK serializes
concurrent migration attempts. See the database conventions for changeset identity,
UTC handling and recovery rules.

## Stop and reset

Stop PostgreSQL while preserving data:

~~~bash
docker compose down
~~~

A destructive local-only reset removes the named volume and all its contents:

~~~bash
docker compose down --volumes
~~~

Never run the volume-removal command against production or data that must be retained.

## Troubleshooting

- Check service state with docker compose ps and logs with docker compose logs postgres.
- Check whether another process uses the configured host port.
- Confirm .env exists and contains all required settings.
- Changing POSTGRES_PASSWORD after volume initialization does not rotate the existing
  database role password; update it inside PostgreSQL or discard only a disposable volume.

## Security boundaries

Use synthetic local test data only. Never commit credentials, production exports,
employee data or biometric data. Production provisioning, backups, network policy and
least-privilege roles require separate deployment controls.
