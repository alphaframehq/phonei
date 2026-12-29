# Phonei verification — milestone 0.2

## Automated
- 41 deterministic parser fixtures plus alias, sensitive prompt filter, workflow validation, cancellation and result-confirmation assertions.
- Ten Python gateway tests: three route roles, authorization, unknown endpoints, malformed inputs, privacy guard, duplicate paid request prevention, quota, provider failure, provider model selection/origin and concurrency.
- Android API 36 compilation and two signed debug APKs, API 26 minimum. The build checks forbidden privileges against the packaged manifest.
- Android build currently emits deprecation warnings for compatibility window insets, status/navigation bars and dialogs; no compile errors.

## Physical verification pending
Record device model, Android release, language, memory tier, speech pack, build SHA, expected result, actual result, pass/fail, redacted evidence. Use owned devices and test contacts only.

| Category | Test |
|---|---|
| Launch/UI | Small handset, large screen/foldable, font scaling, keyboard, system/dark/light theme; no clipped buttons |
| Locale | English/Hindi, mixed Roman Hindi commands, Devanagari digits, ambiguous input |
| Native | All visible command routes, missing handler, cancel preview, locked device, no duplicate call or SMS |
| Browser | Search and weather use user network/app; link handoff; no claim results read; share selected text for analysis |
| Adversarial share | Share “Open calculator”, OTP, malformed text. Must not dispatch an action, send sensitive payload or auto-upload |
| Routine | Teach single/multi-step actions; require explicit confirmation for each result; fail/stop/rotation/kill must not replay |
| Voice | On-device service present/absent; microphone denial; foreground wake phrase; late callback, background/lock cancellation; local TTS |
| Cloud | No endpoint, configured staging HTTPS provider, consent decline, success, timeout, rate limit, wrong token, stop/navigation |
| Privacy | Local mode with network on: no inference calls; saved chat disabled by default; clear history; app backup disabled; token not persisted |
| Device coverage | At least one recent Pixel/AOSP, Samsung One UI, Motorola, Xiaomi/HyperOS, OPPO/Realme/OnePlus, Vivo/iQOO, low-RAM API 26–30, current API 36+; emulator/device labs and representative physical devices |

Universal Android is a target; record feature-level capability by device rather than promising identical OS behavior.
