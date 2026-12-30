#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

: "${DATABASE_URL:?DATABASE_URL must be set}"
: "${BACKUP_AGE_RECIPIENT:?BACKUP_AGE_RECIPIENT must contain an age public recipient}"
BACKUP_OUTPUT_DIR="${BACKUP_OUTPUT_DIR:-./backups}"

for command_name in pg_dump age sha256sum; do
  if ! command -v "$command_name" >/dev/null 2>&1; then
    printf 'Required backup command is unavailable: %s\n' "$command_name" >&2
    exit 127
  fi
done

mkdir -p -- "$BACKUP_OUTPUT_DIR"
chmod 700 -- "$BACKUP_OUTPUT_DIR"
work_dir="$(mktemp -d "${BACKUP_OUTPUT_DIR%/}/.faceattend-backup.XXXXXX")"
cleanup() {
  rm -rf -- "$work_dir"
}
trap cleanup EXIT INT TERM

timestamp="$(date -u +%Y%m%dT%H%M%SZ)"
backup_id="faceattend-postgres-$timestamp-$$"
plain_dump="$work_dir/database.dump"
encrypted_tmp="$work_dir/database.dump.age"
final_dump="$BACKUP_OUTPUT_DIR/$backup_id.dump.age"
final_checksum="$BACKUP_OUTPUT_DIR/$backup_id.dump.age.sha256"

# The plaintext custom-format dump exists only inside the mode-0700 temporary
# directory and is removed by the EXIT trap, including on encryption failure.
pg_dump --format=custom --no-owner --no-acl --dbname="$DATABASE_URL" --file="$plain_dump"
age --recipient "$BACKUP_AGE_RECIPIENT" --output "$encrypted_tmp" "$plain_dump"
test -s "$encrypted_tmp"

# Publish only complete encrypted output. Never write an unencrypted dump to
# the backup destination or print connection strings/recipient values.
mv -- "$encrypted_tmp" "$final_dump"
(
  cd -- "$BACKUP_OUTPUT_DIR"
  sha256sum "$(basename -- "$final_dump")" > "$work_dir/checksum"
)
mv -- "$work_dir/checksum" "$final_checksum"
chmod 600 -- "$final_dump" "$final_checksum"

printf 'Encrypted PostgreSQL backup created: %s\n' "$final_dump"
printf 'Checksum created: %s\n' "$final_checksum"
