# Phonei Android + AI gateway · v0.2 dev

Voice-first Android assistant. Phonei's cloud gateway handles text intelligence only. The Android device owns execution, permissions, local history and reusable commands. Optional local models and dedicated always-on wake recognition remain upcoming milestones.

## What's implemented
- Native chat screen, system/light/dark themes, English/Hindi UI selection, local history opt-in and six functional settings sections.
- Deterministic Hindi/Hinglish/English commands: alarm, timer, calculator, Wi-Fi/Bluetooth settings, system settings, camera, search, HTTPS website, maps, weather search, dialer and SMS composer.
- Teach Phonei: explicit phrase aliases and up to five validated local routine steps. Each step needs review and user result confirmation; no automatic replay after crash or restart.
- Share selected plain text from other apps into Phonei for **analysis only**. Search/weather launch on the device. Web result extraction/headless browser is not implemented.
- Supported on-device speech recognition, language selection and optional installed non-network TTS. The Hey Phonei test uses two one-shot foreground speech sessions; dedicated continuous wake detection is not yet implemented.
- Authenticated, HTTPS-only configurable staging AI client and Python AI gateway with fast/main/analysis model routing, prompt limits, in-memory quota/deduplication and mocked integration tests. Provider reply text cannot execute Android actions.

Play and Direct are separate debug application IDs with the same capabilities in this milestone. No accessibility automation, ADB provisioning, notification access, hidden background recording, payment automation, or security-setting bypass. No public server or API credentials have been provisioned.

## Android build
JDK 17 or 21, Android SDK platform 36, build-tools 36.0.0, zip and Bash. Set ANDROID_HOME and run `bash build.sh`. The script runs pure Java tests, compiles both variants, signs them with a local disposable development key and verifies the resulting APKs and permissions. Output: build/play.apk and build/direct.apk. Preserve the debug key locally across test updates; use separate protected release signing for production.

APK minimum Android 8 (API 26); voice availability is checked at runtime. Neither build minimum nor successful compilation certifies all devices.

## AI server
See [backend setup and tests](backend/README.md). `cd backend && python3 -m unittest -v`. Staging access token is temporary in the Android app; vendor keys stay on the developer's server. Real provider calls are not covered by mocked tests. Use a real HTTPS reverse proxy and staging credentials before connecting the app. Public account-free access requires a proper per-install session/quotas implementation first.

## Evidence and roadmap
See [cross-device verification checklist](docs/TEST-MATRIX.md) and [12-phase roadmap](docs/ROADMAP.md). Build and pure logic tests do not substitute for physical verification. Development is batched into tested commits, with no per-task PRs.
