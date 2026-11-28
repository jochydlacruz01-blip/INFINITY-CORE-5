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
readelf --dyn-syms --wide "${tmp_so}" | grep -q 'infinity_rdp_engine_bootstrap_status'

if readelf --dyn-syms --wide "${tmp_so}" | grep -Eqi 'Java_.*(connect|session|clipboard|drive|redirect)'; then
  echo "::error::Unexpected JNI session or redirection entry point found"
  exit 1
fi

echo "Verified: ${entry} is packaged as ELF64/AArch64."
echo "Verified: diagnostic bootstrap symbol is present."
echo "Verified: no matching JNI session/redirection entry point is exported."
echo "Note: this is the disabled bootstrap, not a linked FreeRDP engine."
