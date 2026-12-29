# Phonei Android + AI gateway · source UX revision (existing APK v0.3 dev)

Voice-first, device-first Android assistant. The cloud gateway handles text intelligence and fixed UI localization only. The device owns execution, permissions, local history, learned routes, preferences, voice and web requests.

## Get started

[Phonei user onboarding and Android client setup](docs/GETTING-STARTED.md) · [Verification matrix](docs/TEST-MATRIX.md) · [Delivery roadmap](docs/ROADMAP.md)

## Android source and verification
The approved orb/home design, separate device/research/automation workspaces, focused voice state, engine-first settings and adaptive layout tokens are now in source. Routing and intent creation are separate from screen composition. See [research, architecture and validation gates](docs/UX-ARCHITECTURE.md) and [interactive design reference](docs/design/phonei-ui-preview.html). The last distributed APK is v0.3 dev. CI prepares temporary emulator packages for the current source.

Verify source without packaging: `ANDROID_HOME=/path/to/sdk bash check.sh`. CI runs core, gateway and Android source checks plus on-device instrumentation on API 30 and 36 emulators.

## Existing v0.3 foundation, retained in source
- Native chat, 6 functional settings categories, system/light/dark themes, separate app UI/AI reply/voice languages. English and Hindi UI built in; Hinglish uses mixed Roman Hindi/English labels. 21 explicit language options plus Auto. The 18 additional UI locales use versioned AI-translated data-only packs, explicitly downloaded through a configured gateway. Cached packs work offline; English fallback before installation. System dialogs and some technical labels retain OS/English text.
- Local language/script heuristics; Android 14+ recognition language detection/switch requests when the installed on-device service supports them. Optional installed non-network TTS. Auto reply mode asks the model to match the latest prompt; explicit language overrides available.
- Local adaptive preference profile: bounded votes for language and frequent safe actions; stable preferences influence Auto UI/voice and show a suggested shortcut. No raw text or learning telemetry uploaded. Reset/disable under Memory & learning. Fuzzy taught-route matching suggests only; repeated user-confirmed routine failures suppress fuzzy suggestions, not explicitly taught routes.
- Deterministic English/Hindi/Hinglish commands and a small exact regional-language grammar: camera, calculator, settings, weather and cancel in supported Indian scripts. Alarm/timer, Wi-Fi/Bluetooth, display, sound, battery, Phonei notification, storage, date/time, data usage, search, HTTPS link, maps, dialer and SMS composer. All actions use native Android handoffs with review.
- Global offline command modules match supported phrases in Spanish, French, German, Portuguese, Arabic, Indonesian and Japanese. Each covers settings, camera, calculator, Wi-Fi, weather, cancel, timers, search and map lookup in supported forms. Phonei can match commands in any module for each request. Teach additional local phrases under Routines & approvals.
- Teach phrases and 1–5 step offline routines; teach-by-doing records only reviewed, successful supported steps after explicit result confirmation, then saves a named local routine; review every step and explicitly confirm its result. No automatic replay after restart. Notification-only reminders support up to eight active routes; posting may be late and cannot execute a routine. No AI-generated executable actions.
- `read https://example.org` fetches one approved static public HTTPS text/HTML document on the phone network. Bounded plain-text preview; no scripts, login, cookies intentionally supplied by Phonei, resources or redirects. Public-host checks are best-effort; this is not a full browser, anti-bot workaround or authenticated browsing agent. A selected excerpt can be prepared for AI analysis after separate user consent. Shared text and reader content never enter the action parser.
- Android assistant Activity shortcut opens the visible composer; on API31+, optional user-selected public VoiceInteractionService and local review session can open after a wake when opt-in, device unlocked and local recognition available. No role auto-selection, hidden capture, context import, unlock or action. See [assistant shortcut](docs/ANDROID-ASSISTANT-SHORTCUT.md) and [Android voice session](docs/ANDROID-VOICE-SESSION.md).
- Personal wake prototype: enroll three acoustic feature samples, then open Settings → Voice & wake word → Hey Phonei for a bounded (60-second) foreground template detector. No raw audio retained. On match, supported on-device one-shot speech recognition opens a transcript for review. The explicitly started hands-free wake listener can continue as a visible microphone foreground service where Android permits; a match posts a generic notification, not an automatic command. No speaker authentication, production accuracy, or verified physical screen-off/locked operation. See [background wake](docs/BACKGROUND-WAKE-LISTENER.md).
- Offline intelligence includes local bounded arithmetic and unit conversions, plus conservative intent suggestions that still require review; not a general local chat LLM. See [offline skills](docs/OFFLINE-SKILLS.md).
- Explicitly debuggable development package users can test their own restricted OpenRouter, Gemini or compatible HTTPS model/API key via a memory-only session, with per-request destination/model/text review. Production package IDs do not expose this feature. See [development API tester](docs/DEVELOPMENT-PROVIDER-TESTER.md).
- Authenticated HTTPS staging AI client and Python gateway with fast/main/analysis routing, fixed-catalog localization, input limits, in-memory quota/deduplication and mocked tests. Provider secrets stay server-side.

Play and Direct have separate debug package IDs and the same current capabilities. No accessibility automation, ADB provisioning, notification reading, hidden recording, payment automation or security bypass. No public backend or live provider credentials provisioned.

## Build and emulator tests
JDK 17/21, Android SDK 36, build-tools 36.0.0, ZIP, Python 3 and Bash. The reader requires checked, pinned runtime JARs; see [dependency staging and transport verification](docs/RESEARCH-READER.md#implemented-transport-and-reproducible-dependency-staging). Run `bash build.sh` with ANDROID_HOME set. Outputs build/play.apk and build/direct.apk. The script runs pure Java regression checks, verifies the generated UI catalog, compiles, signs with a local development key and verifies permissions/signatures. Minimum Android 8 (API 26); runtime features vary by device. Keep release keys separate.

Run `python3 scripts/ui_catalog.py` after edits to literal UI labels; `--check` verifies the committed catalog. Deploy the same version of assets/ui_catalog.json with backend/server.py.

## AI server
See [backend setup](backend/README.md). Tests: `cd backend && python3 -m unittest -v`. Language packs require real provider support and calls; validated against fakes only. Default offline commands do not require a model. Private staging can opt into operator-issued revocable sessions and durable quotas. Public access still needs enrollment, cross-host limits, abuse controls and a verified deployment.

## Remaining release engineering
[Verification matrix](docs/TEST-MATRIX.md) and [12-phase roadmap](docs/ROADMAP.md). Local model weights/runtime, reliable always-on keyword model, phone-side full browser research agent, opt-in collective training with privacy/poisoning controls, production hosting/session auth, OEM physical testing and release signing are pending. Batch development; no PR flood.
