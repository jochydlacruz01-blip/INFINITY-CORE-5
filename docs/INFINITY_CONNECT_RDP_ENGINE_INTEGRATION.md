# INFINITY CONNECT — Controlled RDP engine integration

Status: **integration assessment / dependency selection**. This document does not enable a remote session.

## Selected upstream implementation

- Project: [FreeRDP](https://github.com/FreeRDP/FreeRDP)
- Version: `3.32.1`
- Signed release tag object: `6a416c893c33a902fffb3586d1f3b2201e33a7ed`
- Peeled source commit: `bf217a504e54cc719880c228e82353382cd7d4fa`
- Release tag signature: verified by GitHub for the upstream tag.
- Android implementation: upstream `client/Android/Studio/freeRDPCore` plus JNI/native CMake sources.
- Build requirements documented upstream: Android NDK 29, CMake >= 3.13, native dependency superbuild; supported ABIs include `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`.

The source version is pinned for reproducible review. No Maven artifact is assumed to exist, and no binary SDK is accepted as a substitute for building and reviewing the native source.

## Why the upstream Android wrapper cannot be wired in unchanged

The reviewed upstream `LibFreeRDP.setConnectionInfo(...)` implementation currently:
- adds `/cert:ignore` to its connection arguments;
- adds `/clipboard` by default;
- exposes clipboard text/image JNI methods;
- can add `/drive:sdcard,...` when storage redirection is selected;
- contains optional printer, camera, audio, and other redirection settings.

Those defaults violate INFINITY CONNECT's current security boundary. The Android JNI wrapper files also declare MPL-2.0 notices, while the repository's top-level license is Apache-2.0. Licensing must therefore be tracked per-file/component; the whole upstream tree must not be represented as Apache-2.0-only.

**Decision:** do not consume the upstream Android JNI wrapper as-is. Build a narrow INFINITY-owned adapter over the reviewed FreeRDP core, with no clipboard, drive, printer, camera, audio-input, smartcard, or device-redirection APIs exposed to the app.

## Integration gates

1. Pin and fetch the exact upstream source revision; retain upstream license and NOTICE files and record third-party native dependencies.
2. Create a dedicated Android native library target for `arm64-v8a` first (the current tablet architecture); add other ABIs only after separate validation.
3. Configure the native build to omit clipboard (`cliprdr`) and device/file redirection (`rdpdr`) client channels, and verify the resulting build configuration/artifacts rather than trusting Gradle flags alone.
4. Implement an INFINITY-owned JNI boundary that accepts only a validated endpoint and ephemeral credential buffer. It must not expose clipboard, filesystem, drive, printer, camera, microphone, or device redirection calls.
5. Require NLA/CredSSP and strict certificate validation. Never pass `/cert:ignore`; certificate trust/pinning and changed-certificate behavior must be explicit and testable.
6. Route all public/DNS targets through the selected Android VPN network. Resolve DNS on that VPN and bind the native transport socket to that same network; no fallback to Wi-Fi/mobile default routing.
7. Keep the production factory fail-closed and the UI session action unavailable until the native library, certificate policy, VPN-bound socket behavior, lifecycle/cancellation, and Android device tests all pass.
8. Add tests for disabled redirection, invalid certificates, missing VPN, failed native initialization, cancellation, disconnect cleanup, and absence of session creation when the feature gate is off.

## Current compatibility constraints

INFINITY CORE currently uses Android Gradle Plugin 8.7.3, Kotlin 2.0.21, Gradle 8.9, `compileSdk 35`, and `minSdk 26`. Upstream FreeRDP Android's current build defaults have moved to a newer NDK/toolchain and its Android Studio project has its own Gradle/AndroidX assumptions. The native module must be integrated without replacing INFINITY's root build or blindly importing upstream app modules.

The project's minimum SDK must not be raised just to make a first integration build pass without a separate compatibility decision. The first target is the existing Samsung Galaxy Tab S7 FE LTE (ARM64, Android 14); broader ABI/API support remains a separate gate.

## Explicitly disabled in this phase

- Creating or starting an RDP session.
- Enabling the CONNECT session button or wiring the production engine factory.
- Clipboard synchronization or clipboard image/text transfer.
- File/drive/device redirection and all other peripheral redirection.
- Direct public Internet RDP access or opening inbound port 3389.
- Merging PR #73 or publishing/delivering an APK.

## Completion criteria for the real-engine integration

A green Kotlin build alone is insufficient. Completion requires reproducible native builds for the selected ABI, verified absence of prohibited channels, strict certificate/NLA tests, VPN route enforcement tests at the native socket boundary, lifecycle tests, CI Debug/Release/Lint success, and physical acceptance tests against Windows 10 Pro over a separate network with the tablet on LTE/VPN. Until then, the engine remains disabled and CONNECT is not complete.
