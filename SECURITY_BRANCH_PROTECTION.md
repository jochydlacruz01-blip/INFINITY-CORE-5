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

## Activation path

Open repository `Settings -> Rules -> Rulesets` (or `Settings -> Branches`), create an active rule targeting the exact branch names above, enable the settings listed here, and save. Verify that each rule is active and that a test pull request reports the expected required checks.

## Current limitation

The connected GitHub integration returned HTTP 403 for branch-protection reads because it lacks repository-administration permission. It exposes no branch-protection write action. This document is preparation only; it does not claim that protection has been activated. A repository administrator must perform the activation in GitHub Settings.
