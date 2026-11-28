# INFINITY CONNECT — Controlled RDP engine integration

Status: **dependency assessment and native integration gates**. This document does not enable a remote session.

## Selected upstream implementation

- Project: [FreeRDP](https://github.com/FreeRDP/FreeRDP)
- Latest reviewed stable release at this assessment: `3.33.1` (10 November 2026).
- Signed release tag object: `a3012061a198d5eb6eb2a0aed822cacf6f859e57`.
- Peeled source commit: `65bcca1913a28cbdd7eb913599f692bd2b707991`.
- Upstream tag signature: verified by GitHub (valid signature).
- Android implementation: upstream `client/Android/Studio/freeRDPCore` plus JNI/native CMake sources.

FreeRDP 3.33.1 supersedes the previously assessed 3.32.1. Its release notes identify it as a bugfix/papercut release and list security advisories; the exact release source is pinned above for reproducible review.

## Android compatibility — do not import upstream app module unchanged

The upstream Android Studio project currently defaults to:
- Android Gradle Plugin 9.2.1;
- compile/target API 37 and min API 29 in its release properties;
- NDK 29.0.13113456;
- CMake 4.1.2;
- a standalone Android Studio Gradle project and its own dependencies.

INFINITY currently uses Android Gradle Plugin 8.7.3, Kotlin 2.0.21, Gradle 8.9, `compileSdk 35`, and `minSdk 26`. Importing the upstream Android app/library project directly would pull incompatible build assumptions and could silently raise the supported Android baseline. Do not replace INFINITY's root build or raise minSdk without a separate compatibility decision.

The first device target remains the Samsung Galaxy Tab S7 FE LTE (ARM64, Android 14). Build a narrow native integration against the FreeRDP core, using an INFINITY-owned CMake target; validate the project's minSdk 26 separately. Begin with `arm64-v8a` only.

## Why the upstream Android JNI wrapper cannot be wired in unchanged

The reviewed `LibFreeRDP.setConnectionInfo(...)` in the 3.33.1 Android wrapper:
- exposes connection and session creation methods;
- exposes clipboard text/image JNI methods;
- can add `/drive:sdcard,...` when storage redirection is selected;
- adds `/clipboard` to its connection arguments;
- adds `/cert:ignore` to its connection arguments;
- supports optional printer, camera, audio, microphone, and other redirection settings;
- permits security mode choices other than NLA.

Those defaults violate INFINITY CONNECT's security boundary. The Android JNI wrapper files declare MPL-2.0 notices, while the repository's top-level license is Apache-2.0. Track licenses per-file/component and preserve all upstream and third-party notices; do not represent the complete upstream tree as Apache-2.0-only.

**Decision:** do not consume the upstream Android JNI wrapper as-is. Build a narrow INFINITY-owned adapter over the reviewed FreeRDP core. The app-facing adapter must not expose clipboard, filesystem, drive, printer, camera, microphone, smartcard, or device-redirection APIs.

## Ordered implementation modules

1. **Source and licensing:** pin the signed upstream source; verify the downloaded archive against its published checksum/signature; preserve license/NOTICE files; produce a third-party dependency and license inventory.
2. **Native build foundation:** create a dedicated CMake/NDK target for `arm64-v8a`; compile a minimal native library without session entry points; keep the Kotlin production factory fail-closed.
3. **Channel exclusion:** configure FreeRDP to omit clipboard (`cliprdr`) and device/file redirection (`rdpdr`) client channels. Also disable printer, camera, microphone, smartcard, audio input, and other peripheral redirection not required for the initial remote-display scope. Verify build configuration and resulting symbols/artifacts, not only Gradle flags.
4. **JNI boundary:** expose only initialization/diagnostics and a disabled session interface in this phase. No JNI call may create, connect, or start an RDP session. Do not pass passwords through command-line strings or logs.
5. **Security policy:** require NLA/CredSSP; reject weaker RDP/TLS-only fallback unless a separately reviewed policy explicitly permits it. Enforce strict certificate verification and explicit trust/pinning/change handling. Never pass `/cert:ignore`.
6. **VPN transport boundary:** public/DNS targets must resolve and connect only through the selected Android VPN `Network`. Bind the native transport socket to that network. No Wi-Fi/mobile default-route fallback.
7. **Lifecycle:** test initialization failure, cancellation, cleanup, idempotent shutdown, and stale-state prevention. The session factory and UI action remain disabled.
8. **Verification:** run native build, Kotlin Debug/Release tests, Android Lint, security configuration checks, and inspect the complete diff. Then perform physical tablet-to-Windows 10 Pro tests over separate networks with tablet LTE plus VPN, still without enabling production sessions until explicitly approved.

## Required automated tests

- Build reproducibility and exact upstream revision check.
- No `cliprdr`, `rdpdr`, drive, printer, camera, microphone, smartcard, or peripheral redirection in the native build.
- No `/cert:ignore` or weak security fallback in the INFINITY adapter.
- Certificate mismatch/unknown certificate rejection.
- NLA required and unsupported server authentication rejection.
- Public/DNS endpoint blocked without VPN; DNS and socket bound to the same VPN network.
- No direct fallback if VPN binding fails.
- Native library missing/initialization failure remains fail-closed.
- No session creation when feature gate is disabled.
- Cancellation and disconnect cleanup do not leak credentials or stale connected state.

## Explicitly disabled in this phase

- Creating or starting an RDP session.
- Enabling the CONNECT session button or wiring the production engine factory.
- Clipboard synchronization or clipboard image/text transfer.
- File/drive/device redirection and all peripheral redirection.
- Direct public Internet RDP access or opening inbound port 3389.
- Merging PR #73 or publishing/delivering an APK.

## Completion criteria

A green Kotlin build alone is insufficient. Completion requires reproducible native builds for the selected ABI, verified absence of prohibited channels, strict certificate/NLA tests, VPN route enforcement at the native socket boundary, lifecycle tests, CI Debug/Release/Lint success, physical acceptance tests, and a final security/license review. Until all gates pass, the engine remains disabled and CONNECT is not complete.
