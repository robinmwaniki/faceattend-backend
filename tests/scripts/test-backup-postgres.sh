#!/usr/bin/env bash
set -Eeuo pipefail
trap 'printf "Backup test failed at line %s\\n" "$LINENO" >&2' ERR

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
tmp_root="$(mktemp -d)"
trap 'rm -rf "$tmp_root"' EXIT
mock_bin="$tmp_root/bin"
output="$tmp_root/output"
mkdir -p "$mock_bin" "$output"

cat > "$mock_bin/pg_dump" <<'MOCK'
#!/usr/bin/env bash
set -Eeuo pipefail
output_file=""
for arg in "$@"; do
  case "$arg" in
    --file=*) output_file="${arg#--file=}" ;;
  esac
done
test -n "$output_file"
printf 'synthetic database dump\n' > "$output_file"
MOCK

cat > "$mock_bin/age" <<'MOCK'
#!/usr/bin/env bash
set -Eeuo pipefail
recipient=""
output_file=""
input_file=""
while (($#)); do
  case "$1" in
    --recipient) recipient="$2"; shift 2 ;;
    --output) output_file="$2"; shift 2 ;;
    *) input_file="$1"; shift ;;
  esac
done
test "$recipient" = "age1testrecipient"
test -s "$input_file"
test -n "$output_file"
cp -- "$input_file" "$output_file"
MOCK

chmod +x "$mock_bin/pg_dump" "$mock_bin/age"
export PATH="$mock_bin:$PATH"
export DATABASE_URL="postgresql://test.invalid/faceattend"
export BACKUP_AGE_RECIPIENT="age1testrecipient"
export BACKUP_OUTPUT_DIR="$output"

bash "$repo_root/scripts/backup-postgres.sh" >/dev/null
mapfile -t artifacts < <(find "$output" -maxdepth 1 -type f -print)
test "${#artifacts[@]}" -eq 2
encrypted_file="$(find "$output" -maxdepth 1 -name '*.dump.age' -type f -print -quit)"
checksum_file="$(find "$output" -maxdepth 1 -name '*.dump.age.sha256' -type f -print -quit)"
test -s "$encrypted_file"
test -s "$checksum_file"
grep -q "$(basename "$encrypted_file")" "$checksum_file"
test -z "$(find "$output" -maxdepth 1 -type f ! -name '*.dump.age' ! -name '*.dump.age.sha256' -print -quit)"
test -z "$(find "$output" -mindepth 1 -type d -name '.faceattend-backup.*' -print -quit)"

# Encryption failure must leave no published backup or plaintext residue.
rm -f -- "$output"/*.dump.age "$output"/*.dump.age.sha256
cat > "$mock_bin/age" <<'MOCK'
#!/usr/bin/env bash
exit 9
MOCK
chmod +x "$mock_bin/age"
if bash "$repo_root/scripts/backup-postgres.sh" >/dev/null 2>&1; then
  printf 'Expected encryption failure to fail the backup\n' >&2
  exit 1
fi
test -z "$(find "$output" -maxdepth 1 -type f -print -quit)"
test -z "$(find "$output" -mindepth 1 -type d -name '.faceattend-backup.*' -print -quit)"

printf 'PostgreSQL backup script tests passed\n'
