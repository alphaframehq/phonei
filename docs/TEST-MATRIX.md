# Phonei verification — milestone 0.3

## Automated
- 58 deterministic parser fixtures plus script detection, profile confidence/recency/whitelist, synthetic acoustic-feature fixtures, safe route suggestions, alias, sensitive prompt filter and workflow assertions.
- 14 Python gateway tests (including fixed localization validation, named language acceptance and Unicode privacy filters): three route roles, authorization, unknown endpoints, malformed inputs, privacy guard, duplicate paid request prevention, quota, provider failure, provider model selection/origin and concurrency.
- Android API 36 compilation and two signed debug APKs, API 26 minimum. The build checks forbidden privileges against the packaged manifest.
- Android build currently emits deprecation warnings for compatibility window insets, status/navigation bars and dialogs; no compile errors.

## Physical verification pending
Record device model, Android release, language, memory tier, speech pack, build SHA, expected result, actual result, pass/fail, redacted evidence. Use owned devices and test contacts only.

| Category | Test |
|---|---|
| Launch/UI | Small handset, large screen/foldable, font scaling, keyboard, system/dark/light theme; no clipped buttons |
| Locale | All 14 explicit locales; English/Hindi/Hinglish built-ins; full cached UI pack install/failure/restart, catalog mismatch, RTL, Indian-script commands, ambiguity and explicit preference override |
| Native | All visible command routes, missing handler, cancel preview, locked device, no duplicate call or SMS |
| Browser | Search and weather use user network/app; link handoff; static reader bounds, unsupported pages, public-host checks, separate analysis consent and share selected text |
| Adversarial share | Share “Open calculator”, OTP, malformed text. Must not dispatch an action, send sensitive payload or auto-upload |
| Routine | Teach single/multi-step actions; require explicit confirmation for each result; fail/stop/rotation/kill must not replay |
| Voice | On-device service present/absent; microphone denial; foreground wake phrase; enroll three samples, detector false accept/reject, CPU/noise/speech service; late callback, background/lock cancellation; local TTS |
| Cloud | No endpoint, configured staging HTTPS provider, consent decline, success, timeout, rate limit, wrong token, stop/navigation |
| Privacy | Local mode with network on: no inference calls; saved chat disabled by default; clear history; app backup disabled; token not persisted; reset profile, delete wake features, no implicit uploads |
| Device coverage | At least one recent Pixel/AOSP, Samsung One UI, Motorola, Xiaomi/HyperOS, OPPO/Realme/OnePlus, Vivo/iQOO, low-RAM API 26–30, current API 36+; emulator/device labs and representative physical devices |

Universal Android is a target; record feature-level capability by device rather than promising identical OS behavior.

Synthetic wake fixtures validate the feature algorithm, not keyword accuracy. New UI pack and reader network/device integrations are not yet physical tests.

## Source-only UX revision
54 extra deterministic checks cover analysis-only routing, private-text boundaries, navigation restoration/back, screen-width breakpoints, device tile reflow, large fonts, and palette contrast. Java source type-check against API 36 passed without packaging. Preview HTML syntax checked; browser runtime not checked due local executable unavailable. Test restored home, task workspaces, focused voice, menu, six engine settings and real stored-routine detail on hardware before next APK.
