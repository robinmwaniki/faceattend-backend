#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

: "${BACKUP_AGE_IDENTITY_FILE:?BACKUP_AGE_IDENTITY_FILE must point to the age private identity file}"
backup_file="${1:?Usage: bash scripts/verify-postgres-backup.sh <backup.dump.age>}"
checksum_file="${backup_file}.sha256"

for command_name in age sha256sum pg_restore; do
  if ! command -v "$command_name" >/dev/null 2>&1; then
    printf 'Required restore verification command is unavailable: %s\\n' "$command_name" >&2
    exit 127
  fi
done

if [[ ! -f "$backup_file" || ! -s "$backup_file" ]]; then
  printf 'Encrypted backup is missing or empty.\\n' >&2
  exit 1
fi
if [[ ! -f "$checksum_file" || ! -s "$checksum_file" ]]; then
  printf 'Backup checksum file is missing or empty.\\n' >&2
  exit 1
fi
if [[ ! -f "$BACKUP_AGE_IDENTITY_FILE" || ! -r "$BACKUP_AGE_IDENTITY_FILE" ]]; then
  printf 'Age identity file is unavailable or unreadable.\\n' >&2
  exit 1
fi

backup_dir="$(cd -- "$(dirname -- "$backup_file")" && pwd)"
backup_name="$(basename -- "$backup_file")"
(
  cd -- "$backup_dir"
  sha256sum --check --status -- "$(basename -- "$checksum_file")"
) || {
  printf 'Backup checksum verification failed.\\n' >&2
  exit 1
}

work_dir="$(mktemp -d "${TMPDIR:-/tmp}/faceattend-restore-check.XXXXXX")"
cleanup() {
  rm -rf -- "$work_dir"
}
trap cleanup EXIT INT TERM
plain_dump="$work_dir/database.dump"

# Decrypt only into a private temporary workspace. Never restore or modify a
# database here: --list validates that pg_restore can parse the archive.
age --decrypt --identity "$BACKUP_AGE_IDENTITY_FILE" --output "$plain_dump" "$backup_file"
test -s "$plain_dump"
pg_restore --list "$plain_dump" >/dev/null

printf 'Encrypted backup checksum and PostgreSQL archive structure verified: %s\\n' "$backup_file"
