# Local development environment

This setup provides a private, persistent PostgreSQL 17 instance for local development.
It does not contain application data, employee records, camera captures or biometric
templates. Do not connect a production environment to this Compose stack.

## Prerequisites

- Docker Engine with the Compose plugin, or Docker Desktop with Compose.
- JDK 21.
- Maven 3.9 or newer.

## First-time setup

From the repository root, create a local environment file:

~~~bash
cp .env.example .env
~~~

On Windows PowerShell:

~~~powershell
Copy-Item .env.example .env
~~~

Edit .env and replace POSTGRES_PASSWORD with a strong, unique local-only value.
The example value is a placeholder and must not be reused. The .env file is ignored
by Git and must never be committed.

Start PostgreSQL:

~~~bash
docker compose up -d postgres
docker compose ps
docker compose logs -f postgres
~~~

Wait until the service reports healthy. The health check uses pg_isready against the
configured database and user.

## Connection details

| Setting | Local value |
|---|---|
| Host | 127.0.0.1 |
| Port | Value of POSTGRES_PORT (default 5432) |
| Database | Value of POSTGRES_DB |
| Username | Value of POSTGRES_USER |
| Password | Value of POSTGRES_PASSWORD |

The port is bound to loopback only; it is not exposed on the machine's external network
interfaces. If port 5432 is already in use, change POSTGRES_PORT in .env.

The backend uses these credentials through DB_URL, DB_USERNAME and DB_PASSWORD. The
Compose .env file is read by Docker Compose, not automatically exported into a shell
running the Java process. Set the variables in your shell before starting the backend.
For PowerShell:

~~~powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/faceattend"
$env:DB_USERNAME = "faceattend_local"
$env:DB_PASSWORD = "<the password you set in .env>"
mvn spring-boot:run
~~~

For Bash:

~~~bash
export DB_URL=jdbc:postgresql://localhost:5432/faceattend
export DB_USERNAME=faceattend_local
export DB_PASSWORD='<the password you set in .env>'
mvn spring-boot:run
~~~

On first startup, Flyway applies the versioned migrations from
src/main/resources/db/migration. The application validates migration history and
does not enable Flyway clean or automatic baseline adoption. See the database conventions
document for migration authoring, UTC handling and recovery rules.

## Stop and reset

Stop the database while preserving its data:

~~~bash
docker compose down
~~~

Start it again with docker compose up -d postgres.

**Destructive local-only reset:** remove the named volume and permanently delete this
local database's contents:

~~~bash
docker compose down --volumes
~~~

Never run the volume-removal command against production or any environment containing
data that must be retained.

## Troubleshooting

- Check service state with docker compose ps.
- Read startup output with docker compose logs postgres.
- Check whether another process is using the configured host port.
- Confirm that .env exists and contains all four required settings.
- If credentials are changed after the database volume has already been initialized,
  changing environment variables alone does not rotate the existing database password.
  Update the role inside PostgreSQL or remove the local volume only if its data can be
  discarded.

## Security boundaries

- Use only synthetic local test data.
- Never commit .env, passwords, production exports, employee data or biometric data.
- Keep database credentials out of source code and browser configuration.
- The Compose database is for developer machines only; production database provisioning,
  backups, network policy and least-privilege roles require separate deployment controls.
