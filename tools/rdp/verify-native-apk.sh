#!/usr/bin/env bash
set -euo pipefail
apk_path="${1:-}"
if [[ -z "${apk_path}" || ! -s "${apk_path}" ]]; then
  echo "Usage: $0 <release-apk>" >&2
  exit 2
fi
readonly abi="arm64-v8a"
readonly required_libraries=(
  "libfreerdp-android.so" "libfreerdp-client3.so" "libfreerdp3.so"
  "libwinpr3.so" "libcrypto.so" "libssl.so" "liburiparser.so"
  "libsqlcipher.so" "libinfinity_rdp_bootstrap.so"
)
tmp_dir="$(mktemp -d)"
trap 'rm -rf "${tmp_dir}"' EXIT
apk_entries="${tmp_dir}/entries.txt"
unzip -Z1 "${apk_path}" > "${apk_entries}"
for library in "${required_libraries[@]}"; do
  entry="lib/${abi}/${library}"
  if ! grep -Fxq "${entry}" "${apk_entries}"; then
    echo "::error::Required restored native dependency is missing: ${entry}"
    exit 1
  fi
  extracted="${tmp_dir}/${library}"
  unzip -p "${apk_path}" "${entry}" > "${extracted}"
  test -s "${extracted}"
  readelf -h "${extracted}" | grep -Eq 'Class:[[:space:]]+ELF64'
  readelf -h "${extracted}" | grep -Eq 'Machine:[[:space:]]+AArch64'
done
bootstrap="${tmp_dir}/libinfinity_rdp_bootstrap.so"
exported_symbols="$(
  readelf --dyn-syms --wide "${bootstrap}" |
    awk '/^[[:space:]]*[0-9]+:/ && ($5 == "GLOBAL" || $5 == "WEAK") && ($6 == "DEFAULT" || $6 == "PROTECTED") && $7 != "UND" { print $8 }' |
    sort -u
)"
if [[ "${exported_symbols}" != "infinity_rdp_engine_bootstrap_status" ]]; then
  echo "::error::Unexpected ARM64 bootstrap exports: ${exported_symbols:-<none>}"
  exit 1
fi
dex_strings="${tmp_dir}/dex-strings.txt"
: > "${dex_strings}"
while IFS= read -r dex; do
  unzip -p "${apk_path}" "${dex}" | strings >> "${dex_strings}"
done < <(grep -E '^classes([0-9]+)?\.dex$' "${apk_entries}")
required_classes=(
  "com/infinity/core/InfinityConnectEnrollmentPanelKt"
  "com/infinity/core/InfinityConnectRemoteDesktopPanelKt"
  "com/infinity/core/InfinityConnectFileTransferPanelKt"
  "com/infinity/core/InfinityFreeRdpClient"
  "com/infinity/core/InfinityConnectSessionSupervisorService"
  "com/freerdp/freerdpcore/application/GlobalApp"
)
for class_name in "${required_classes[@]}"; do
  if ! grep -Fq "${class_name}" "${dex_strings}"; then
    echo "::error::Required CONNECT class is missing from DEX: ${class_name}"
    exit 1
  fi
done
echo "Verified: FreeRDP, OpenSSL, SQLCipher and bootstrap ARM64 libraries are packaged."
echo "Verified: secure enrollment, file transfer, remote desktop and session supervisor classes are packaged."
