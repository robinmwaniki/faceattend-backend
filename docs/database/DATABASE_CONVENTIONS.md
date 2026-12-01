# Database and migration conventions

## Ownership and scope

PostgreSQL is the persistent system of record for FaceAttend. Flyway owns schema
evolution. Hibernate schema generation is not used to create or update production
schemas. The F06 baseline is intentionally domain-neutral: it creates only
platform_metadata. Employee, attendance, kiosk and biometric tables must be introduced
by their own reviewed issues after their domain models and privacy requirements are
approved.

## Naming

- Use lowercase snake_case for schemas, tables, columns, indexes and constraints.
- Use singular, descriptive table names.
- Name primary keys id; name foreign keys with a _id suffix.
- Name unique constraints uq_<table>_<columns> and check constraints
  ck_<table>_<purpose>.
- Name indexes idx_<table>_<columns>.
- Declare foreign keys and uniqueness in PostgreSQL; do not rely only on application
  validation.
- Add indexes for measured query paths and foreign-key access patterns, not speculatively.

## Identifiers

Use PostgreSQL UUID primary keys. Generate identifiers in the database with
gen_random_uuid() where appropriate or in the application with a UUID generator.
Do not use sequential employee-facing identifiers as primary keys.

## Time

- Persist instants in TIMESTAMPTZ (timestamp with time zone).
- Treat stored values as UTC instants; PostgreSQL normalizes the instant and renders it
  in the connection timezone.
- Set application/database connections to UTC. Convert to Africa/Nairobi only at
  presentation and policy boundaries.
- Use Instant for absolute event times and LocalDate/LocalTime for local calendar
  and shift concepts where appropriate.
- Do not store local wall-clock timestamps for events that represent a real instant.

## Migration authoring

- Store migrations in src/main/resources/db/migration.
- Use Flyway versioned names: V<version>__<short_description>.sql.
- Never edit a migration after it has been applied to a shared environment. Add a new
  forward migration instead.
- Keep each migration focused, deterministic and transaction-safe where PostgreSQL
  supports transactional DDL.
- Include constraints and indexes in the migration that introduces the relevant table.
- Review generated SQL and test against a clean PostgreSQL database before merge.
- Do not place employee, attendance, facial template or image data in migrations or
  fixtures.

## Bootstrap and validation

The application validates applied migrations on startup and applies pending migrations.
baseline-on-migrate remains disabled so an unexpected pre-existing schema cannot be
silently adopted. Flyway's clean operation is disabled in application configuration.
A clean local database can be recreated only by the explicit local Docker volume reset
documented in the local development guide.

The integration test starts an isolated PostgreSQL 17.6 container and verifies the
baseline migration and resulting column types. CI must run this test with Docker
available. Migration validation is part of the normal Maven verification lifecycle.

## Recovery and rollback

Do not use automatic down-migrations in production. For a faulty migration, stop
deployment, assess whether it was applied, restore from a verified backup if necessary,
and issue a corrective forward migration. Destructive data changes require a reviewed
backup and recovery plan before execution. Test restoration before resuming writes.
Never run local volume reset commands against production.

## Credentials and privileges

Use distinct credentials for local development, CI and production. Production migration
credentials must be narrowly scoped to schema changes and must not be used by the
runtime application account. Runtime credentials should have only the DML permissions
required by the deployed modules. Supply credentials through a managed secret store or
environment injection; never commit secrets.
