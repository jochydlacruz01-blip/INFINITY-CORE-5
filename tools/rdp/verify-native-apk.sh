#!/usr/bin/env bash
set -euo pipefail

apk_path="${1:-}"
if [[ -z "${apk_path}" || ! -s "${apk_path}" ]]; then
  echo "Usage: $0 <release-apk>" >&2
  exit 2
fi

entry="lib/arm64-v8a/libinfinity_rdp_bootstrap.so"
if ! unzip -Z1 "${apk_path}" | grep -Fxq "${entry}"; then
  echo "::error::ARM64 INFINITY native bootstrap is missing from the APK"
  exit 1
fi

tmp_so="$(mktemp)"
trap 'rm -f "${tmp_so}"' EXIT
unzip -p "${apk_path}" "${entry}" > "${tmp_so}"
test -s "${tmp_so}"

readelf -h "${tmp_so}" | grep -Eq 'Class:[[:space:]]+ELF64'
readelf -h "${tmp_so}" | grep -Eq 'Machine:[[:space:]]+AArch64'

# Fail closed: the bootstrap may expose exactly one defined, externally visible
# dynamic symbol. This prevents accidental JNI/session/transport APIs from
# entering the APK even if their names do not match a deny-list.
exported_symbols="$(
  readelf --dyn-syms --wide "${tmp_so}" |
    awk '
      /^[[:space:]]*[0-9]+:/ &&
      ($5 == "GLOBAL" || $5 == "WEAK") &&
      ($6 == "DEFAULT" || $6 == "PROTECTED") &&
      $7 != "UND" {
        print $8
      }
    ' |
    sort -u
)"
expected_symbols="infinity_rdp_engine_bootstrap_status"
if [[ "${exported_symbols}" != "${expected_symbols}" ]]; then
  echo "::error::Unexpected ARM64 bootstrap exports."
  echo "Expected exactly: ${expected_symbols}"
  echo "Found: ${exported_symbols:-<none>}"
  exit 1
fi

echo "Verified: ${entry} is packaged as ELF64/AArch64."
echo "Verified: only the disabled diagnostic bootstrap symbol is exported."
echo "Note: this is not a linked FreeRDP engine and cannot create RDP sessions."
