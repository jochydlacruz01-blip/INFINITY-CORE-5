#!/usr/bin/env bash
set -euo pipefail

# Recreate the exact FreeRDP source tree expected by freerdp-core.
# The signed upstream tag and peeled commit are checked again by verify-freerdp-source.sh.
readonly upstream="https://github.com/FreeRDP/FreeRDP.git"
readonly tag="3.33.1"
readonly expected_tag_object="a3012061a198d5eb6eb2a0aed822cacf6f859e57"
readonly expected_commit="65bcca1913a28cbdd7eb913599f692bd2b707991"

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
checkout_dir="${repo_root}/external/FreeRDP"
mkdir -p "${repo_root}/external"

if [[ -e "${checkout_dir}" && ! -d "${checkout_dir}/.git" ]]; then
  echo "::error::${checkout_dir} exists but is not a Git checkout; refusing to overwrite it."
  exit 1
fi

if [[ -d "${checkout_dir}/.git" ]]; then
  existing_tag="$(git -C "${checkout_dir}" rev-parse "refs/tags/${tag}" 2>/dev/null || true)"
  existing_head="$(git -C "${checkout_dir}" rev-parse HEAD 2>/dev/null || true)"
  if [[ "${existing_tag}" == "${expected_tag_object}" && "${existing_head}" == "${expected_commit}" ]]; then
    test -f "${checkout_dir}/client/Android/Studio/freeRDPCore/src/main/java/com/freerdp/freerdpcore/services/LibFreeRDP.java"
    test -f "${checkout_dir}/client/Android/Studio/freeRDPCore/src/main/cpp/CMakeLists.txt"
    echo "Pinned FreeRDP source is already present and verified."
    exit 0
  fi
fi

if [[ ! -d "${checkout_dir}/.git" ]]; then
  git clone --quiet --filter=blob:none --depth=1 --no-checkout "${upstream}" "${checkout_dir}"
fi

git -C "${checkout_dir}" fetch --quiet --no-tags --depth=1 origin \
  "refs/tags/${tag}:refs/tags/${tag}"

actual_tag_object="$(git -C "${checkout_dir}" rev-parse "refs/tags/${tag}")"
actual_commit="$(git -C "${checkout_dir}" rev-parse "refs/tags/${tag}^{commit}")"

if [[ "${actual_tag_object}" != "${expected_tag_object}" ]]; then
  echo "::error::FreeRDP tag object mismatch: ${actual_tag_object}"
  exit 1
fi
if [[ "${actual_commit}" != "${expected_commit}" ]]; then
  echo "::error::FreeRDP source commit mismatch: ${actual_commit}"
  exit 1
fi

git -C "${checkout_dir}" checkout --quiet --detach "${expected_commit}"
test "$(git -C "${checkout_dir}" rev-parse HEAD)" = "${expected_commit}"
test -f "${checkout_dir}/client/Android/Studio/freeRDPCore/src/main/java/com/freerdp/freerdpcore/services/LibFreeRDP.java"
test -f "${checkout_dir}/client/Android/Studio/freeRDPCore/src/main/cpp/CMakeLists.txt"

echo "Checked out pinned FreeRDP 3.33.1 source at ${expected_commit}."
