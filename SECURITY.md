# Security Policy

## Reporting a vulnerability

Do not publish exploit details, credentials, private keys, certificates, personal data,
or a working attack against INFINITY in a public issue or pull request.

Use GitHub's **Security** tab and its private vulnerability reporting option, if enabled
for this repository. If private reporting is unavailable, contact the repository owner
through a private GitHub channel before disclosing technical details publicly.

Include the affected component, branch or release, impact, reproducible steps that do
not expose real user data, and any suggested mitigation.

## Scope

This policy covers INFINITY-CORE-5, including the Android application, INFINITY CONNECT,
the Windows Companion, remote-session authorization, certificate handling, file transfer,
and the repository's CI/CD workflows.

## Security expectations

- Never commit passwords, access tokens, private keys, production signing material, or
  real enrollment certificates.
- Keep remote desktop and file-transfer features disabled until their security gates
  and end-to-end acceptance tests pass.
- Treat CI success as evidence for the checks actually executed, not as proof that the
  entire product is invulnerable.
- Report suspected unauthorized commits, collaborators, workflow changes, or releases
  privately and preserve commit SHAs and timestamps for investigation.
