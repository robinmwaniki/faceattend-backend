#!/usr/bin/env bash
set -Eeuo pipefail
trap 'printf "Restore verification test failed at line %s\\n" "$LINENO" >&2' ERR

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
tmp_root="$(mktemp -d)"
trap 'rm -rf "$tmp_root"' EXIT
mock_bin="$tmp_root/bin"
backup_dir="$tmp_root/backups"
mkdir -p "$mock_bin" "$backup_dir"
export PATH="$mock_bin:$PATH"
export BACKUP_AGE_IDENTITY_FILE="$tmp_root/recovery-identity.txt"
printf 'synthetic private identity\n' > "$BACKUP_AGE_IDENTITY_FILE"
backup_file="$backup_dir/synthetic.dump.age"
printf 'synthetic encrypted archive\n' > "$backup_file"
sha256sum "$(basename "$backup_file")" > "$backup_file.sha256" 2>/dev/null || true
(cd "$backup_dir" && sha256sum "$(basename "$backup_file")" > "$(basename "$backup_file").sha256")

cat > "$mock_bin/age" <<'MOCK'
#!/usr/bin/env bash
set -Eeuo pipefail
test "$1" = "--decrypt"
shift
test "$1" = "--identity"
identity="$2"
shift 2
test -s "$identity"
test "$1" = "--output"
output="$2"
input="$3"
test -s "$input"
cp -- "$input" "$output"
MOCK

cat > "$mock_bin/pg_restore" <<'MOCK'
#!/usr/bin/env bash
set -Eeuo pipefail
test "$1" = "--list"
test -s "$2"
if [[ "${PG_RESTORE_SHOULD_FAIL:-0}" == "1" ]]; then
  exit 8
fi
printf 'synthetic archive table of contents\n'
MOCK
chmod +x "$mock_bin/age" "$mock_bin/pg_restore"

bash "$repo_root/scripts/verify-postgres-backup.sh" "$backup_file" >/dev/null
test -z "$(find "${TMPDIR:-/tmp}" -maxdepth 1 -type d -name 'faceattend-restore-check.*' -print -quit)"

# A tampered artifact must fail checksum validation before decryption.
printf 'tampered' >> "$backup_file"
if bash "$repo_root/scripts/verify-postgres-backup.sh" "$backup_file" >/dev/null 2>&1; then
  printf 'Expected checksum mismatch to fail verification\n' >&2
  exit 1
fi

# A corrupt archive must fail parsing and still remove decrypted plaintext.
printf 'synthetic encrypted archive\n' > "$backup_file"
(cd "$backup_dir" && sha256sum "$(basename "$backup_file")" > "$(basename "$backup_file").sha256")
export PG_RESTORE_SHOULD_FAIL=1
if bash "$repo_root/scripts/verify-postgres-backup.sh" "$backup_file" >/dev/null 2>&1; then
  printf 'Expected pg_restore archive validation failure\n' >&2
  exit 1
fi
test -z "$(find "${TMPDIR:-/tmp}" -maxdepth 1 -type d -name 'faceattend-restore-check.*' -print -quit)"

printf 'PostgreSQL backup verification tests passed\n'
