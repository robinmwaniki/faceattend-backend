# Database and migration conventions

## Ownership and scope

See [the domain schema and data ownership proposal](DOMAIN_SCHEMA.md) for the ERD, data dictionary, table ownership, privacy classifications and migration sequencing.

PostgreSQL is the persistent system of record for FaceAttend. Liquibase owns schema
evolution. Hibernate schema generation is not used to create or update production
schemas. The baseline is intentionally domain-neutral: it creates only platform_metadata.
Employee, attendance, kiosk and biometric tables must be introduced by their own reviewed
issues after their domain models and privacy requirements are approved.

## Naming

- Use lowercase snake_case for schemas, tables, columns, indexes and constraints.
- Use singular, descriptive table names.
- Name primary keys id; name foreign keys with a _id suffix.
- Name unique constraints uq_<table>_<columns> and check constraints ck_<table>_<purpose>.
- Name indexes idx_<table>_<columns>.
- Declare foreign keys and uniqueness in PostgreSQL; do not rely only on application validation.
- Add indexes for measured query paths and foreign-key access patterns, not speculatively.

## Identifiers and time

Use PostgreSQL UUID primary keys, generated with gen_random_uuid() where appropriate.
Persist instants in TIMESTAMPTZ, treat stored values as UTC instants, and convert to
Africa/Nairobi only at presentation and policy boundaries. Use Instant for absolute event
times and LocalDate/LocalTime for local calendar and shift concepts.

## Migration authoring

- Master changelog: src/main/resources/db/changelog/db.changelog-master.xml.
- Included changesets: src/main/resources/db/changelog/changes/.
- Each changeset has a stable unique id and author; id, author and changelog path form its identity.
- Never edit an applied changeset in a shared environment. Add a new forward changeset.
- Keep changesets focused, deterministic and transaction-safe where PostgreSQL supports it.
- Include constraints and indexes with the changeset that introduces the relevant table.
- Include explicit rollback only where rollback is safe; production recovery remains forward-first.
- Review generated SQL and test against a clean PostgreSQL database before merge.
- Never put employee, attendance, facial template or image data in changelogs or fixtures.

## Bootstrap and validation

Liquibase validates the changelog and applies pending changesets on startup. drop-first is
disabled. DATABASECHANGELOG and DATABASECHANGELOGLOCK are migration metadata; do not
modify them manually. CI must run migration integration tests against PostgreSQL.

## Recovery and rollback

Do not use automatic down-migrations in production. For a faulty changeset, stop deployment,
assess whether it was applied, restore from a verified backup if necessary, and issue a
corrective forward changeset. Destructive data changes require a reviewed backup and
recovery plan. Test restoration before resuming writes.

## Credentials and privileges

Use distinct credentials for local development, CI and production. Production migration
credentials must be narrowly scoped to schema changes and must not be used by the runtime
application account. Runtime credentials should have only required DML permissions.
Supply credentials through a managed secret store or environment injection; never commit secrets.
