# INFINITY repository branch protection

This file documents the repository settings that must be enabled by a repository administrator.
A CODEOWNERS file alone does not enforce review or prevent direct pushes.

## Branches in scope

- `main`
- `INFINITY-0.11-VIRTUAL-DESKTOPS`

## Required settings

For each branch, create an active GitHub branch protection rule or repository ruleset with:

1. Require a pull request before merging.
2. Require the branch to be up to date before merging.
3. Require successful CI checks before merging. For the integration branch, require:
   - `Android compile, unit tests and lint (no APK)`
   - `Build FreeRDP native libraries (arm64-v8a; no APK)`
   - `build-and-test`
4. Require conversation resolution.
5. Block force pushes and branch deletion.
6. Apply the rule to administrators; do not grant routine bypass.
7. Do not require code-owner approval until a second independent reviewer is available. A repository owner cannot approve their own pull request.
8. Do not enable signed-commit enforcement until commit signing is configured and verified.

## Branch-specific rollout

### `INFINITY-0.11-VIRTUAL-DESKTOPS`

The Android Source Gate, FreeRDP native verification, and Windows Companion workflows are present on the integration line. Configure these required checks:

- `Android compile, unit tests and lint (no APK)`
- `Build FreeRDP native libraries (arm64-v8a; no APK)`
- `build-and-test`

### `main`

Use a two-stage rollout:

1. Immediately require pull requests, conversation resolution, and block force pushes/deletions. Do not enable required checks that do not yet exist on the base branch.
2. Before making the first full integration merge, add the source-only Android, FreeRDP native, and Windows Companion PR workflows to `main`, and remove its automatic APK build paths. Then make the three checks above required.

The current `main` workflow set is legacy: it lacks the Android Source Gate, FreeRDP native and Windows Companion PR checks, and has automatic debug-APK workflows. Do not mark main fully protected by CI until those are replaced and verified.

## Activation path

Open repository `Settings -> Rules -> Rulesets` (or `Settings -> Branches`), create active rules targeting the exact branch names above, enable the applicable settings, and save. Verify each rule is active and that a test pull request reports the expected required checks.

## Current observed state and limitation

- The repository Rulesets API returned an empty list (`[]`) during this audit.
- The branch-protection read endpoint returned HTTP 403 because the connected GitHub App installation lacks repository-administration permission.
- The connected integration exposes no branch-protection write action.

Therefore the rules above are prepared but **not activated**. A repository administrator must enable them in GitHub Settings. This document and CODEOWNERS do not themselves prevent direct pushes or force pushes.
