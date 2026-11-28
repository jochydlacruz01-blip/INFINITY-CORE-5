#!/usr/bin/env bash
set -euo pipefail

# Source provenance gate only. This does not compile or enable an RDP client.
readonly upstream="https://github.com/FreeRDP/FreeRDP.git"
readonly tag="3.33.1"
readonly expected_tag_object="a3012061a198d5eb6eb2a0aed822cacf6f859e57"
readonly expected_commit="65bcca1913a28cbdd7eb913599f692bd2b707991"

work_dir="$(mktemp -d)"
trap 'rm -rf "$work_dir"' EXIT

git -C "$work_dir" init --quiet
git -C "$work_dir" fetch --quiet --no-tags --depth=1 \
  "$upstream" "refs/tags/$tag:refs/tags/$tag"

actual_tag_object="$(git -C "$work_dir" rev-parse "refs/tags/$tag")"
actual_commit="$(git -C "$work_dir" rev-parse "refs/tags/$tag^{commit}")"

if [[ "$actual_tag_object" != "$expected_tag_object" ]]; then
  echo "::error::FreeRDP tag object mismatch: $actual_tag_object"
  exit 1
fi

if [[ "$actual_commit" != "$expected_commit" ]]; then
  echo "::error::FreeRDP source commit mismatch: $actual_commit"
  exit 1
fi

# Require an annotated, signed tag object; GitHub's upstream release page
# independently reports this exact tag as signature-verified.
if ! git -C "$work_dir" cat-file tag "$tag" | grep -q -- '-----BEGIN PGP SIGNATURE-----'; then
  echo "::error::FreeRDP release tag has no embedded signature"
  exit 1
fi

license_files="$(git -C "$work_dir" ls-tree -r --name-only "$expected_commit" |
  grep -E '(^|/)(LICENSE|LICENSE\\.[^/]+|COPYING|NOTICE)(\\.|$)' || true)"
if ! grep -qx 'LICENSE' <<<"$license_files"; then
  echo "::error::Expected upstream root LICENSE file was not found"
  exit 1
fi

archive_sha256="$(
  git -C "$work_dir" archive --format=tar "$expected_commit" |
    sha256sum | awk '{print $1}'
)"

echo "FreeRDP tag: $tag"
echo "Tag object: $actual_tag_object"
echo "Source commit: $actual_commit"
echo "Deterministic git-archive SHA-256: $archive_sha256"
echo "License/notice paths discovered:"
printf '%s\n' "$license_files"
echo "Source provenance gate passed; no RDP session code was built or enabled."
