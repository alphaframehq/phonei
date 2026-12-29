# Phonei verification — milestone 0.3

## Automated
- 576 deterministic parser fixtures plus script detection, profile confidence/recency/whitelist, synthetic acoustic-feature fixtures, safe route suggestions, alias, sensitive prompt filter and workflow assertions.
- The Python gateway suite covers route roles, authorization, localization, validation, privacy, quota, provider failures and concurrency. Opt-in session tests cover expiry, rotation, revoke, atomic duplicate prevention and persistent quotas with a fake provider. Pure service-pool selection, patch preview and Admin approval tests cover typed data-only proposals, not admin execution/live routing/runtime apply. OpenAPI contract tests and strict ambiguous-header/body deadline loopback tests verify current public API behavior. Operator-managed staging invite tests exercise disabled default, expiry, one-time redemption and invalidation without public signup. Paired Unicode and malformed-text fixtures verify inspection-only normalization, raw accepted text, and no quota/provider reservation on blocked text.
- 173 deterministic source assertions cover routing, approvals, handoffs, navigation, layout, contrast, routine editing, the versioned checkpoint, explicit recovery, and notification-only reminders. Real abrupt process-kill, lock and storage-failure behavior still need physical validation. See CI for current counts.
- 22 dedicated synthetic wake checks cover partial reads, unchanged templates, speech/noise handling, reset and foreground handoff policy. These do not test physical microphones or accuracy.
- 54 focused client gateway checks cover HTTPS origin binding, same-origin reuse, cross-origin or malformed endpoint rejection, and session clearing.
- 67 focused reader representation/preview checks cover exact content types, supported charsets and Unicode, byte-order marks, conflicting headers and unexpected content encoding. Live public HTTPS behavior is separate.
- 49 synthetic reader IP-address policy checks and 50 actual pinned-client synthetic route/dial checks verify checked routes and reject disallowed candidates without live network connections. Android HTTPS behavior is still pending.
- 19 one-shot speech session checks and 44 offline capability model checks supplement foreground voice tests; these do not measure physical recognition. 15 local capability-query token checks cover cancel/timeout/current callback, and research accessibility and navigation checks cover system bars, input presentation and scroll/action bounds. The [third CI](https://github.com/alphaframehq/phonei/actions/runs/52530754641) originally failed the API36 compact-dark-large-font Home card click; the revised test requires complete actionable bounds, actual destination verification and one additional pre-click screenshot. Real language callback and delayed notification delivery remain pending. Alias identity and accepted/rejected preference fixtures are included in the parser suite.
- [Reader packaging inventory](RESEARCH-READER-QA.md) verifies pinned JARs, exact Java resources, SBOM and license metadata on both development variants. Stored fixture QA is opt-in; no live test claim.
- 80 pure onboarding model checks and 21 pure multi-reminder book and 26 ledger checks do not mean the app has live onboarding or multiple reminders wired. 106 combined gateway status/activation mock checks cover origin-bound read-only status, protected one-time activation, no retry, stale results and generic errors. Real staged server status/activation UI has not been exercised.
- Actual repair CI passed the controlled HTTPS preview/cancel path; the next pinned fixture suite adds supported body plus unsupported PNG rejection (three cases). Negative redirect, physical-device/network variants and live provider behavior are still pending.
- Android API 36 compilation and two temporary signed debug APK variants, API 26 minimum. The build checks forbidden privileges against the packaged manifest.
- Android build currently emits deprecation warnings for compatibility window insets, status/navigation bars and dialogs; no compile errors.

## Physical verification pending
Record device model, Android release, language, memory tier, speech pack, build SHA, expected result, actual result, pass/fail, redacted evidence. Use owned devices and test contacts only.

| Category | Test |
|---|---|
| Launch/UI | Small handset, large screen/foldable, font scaling, keyboard, system/dark/light theme; no clipped buttons |
| Locale | All 21 explicit locales; English/Hindi/Hinglish built-ins; full cached UI pack install/failure/restart, catalog mismatch, RTL, Indian-script commands, ambiguity and explicit preference override |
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
The initial source-only UX milestone added 54 deterministic checks covering analysis-only routing, private-text boundaries, navigation restoration/back, screen-width breakpoints, device tile reflow, large fonts, and palette contrast. Java source type-check against API 36 passed without packaging. Preview HTML syntax checked; browser runtime not checked due local executable unavailable. Test restored home, task workspaces, focused voice, menu, six engine settings and real stored-routine detail on hardware before next APK.

## Android handoff recovery

- If Android cannot handle a search, weather or map request, review the displayed web provider and query, then open or cancel the link. If Android blocks a launch, show the blocked result. Android recommends attempting the intent and handling unavailable activities. [Android package visibility guidance](https://developer.android.com/training/package-visibility/use-cases)
- Test an encoded Unicode place name on a phone with an available browser and no app that handles the map intent. The link should open a place search. [Google Maps URLs](https://developers.google.com/maps/documentation/urls/get-started)
- Test a saved routine with a weather step. A successful native or web handoff should wait for result confirmation. A failed or declined handoff should leave the step pending. Submit a separate draft while the routine is active and confirm its contents stay in the composer.
- Verify the date and time, data usage, Phonei notification and system settings tiles reach the review dialog and open their respective Android settings where supported.

## Scoped approvals

- Allow Wi-Fi once and reopen it. The second request should ask again. Save a Wi-Fi approval and verify a new direct Wi-Fi request opens it. Bluetooth should still ask.
- After saving Wi-Fi approval, verify a taught Wi-Fi phrase, a suggestion and a routine step still require review. Lock the device or leave Phonei before approving and verify the handoff stays gated.
- Revoke a selected scope or reset all approvals from Permissions & privacy. Verify the next matching direct request asks again. Cancel a new approval, or run where the target launch fails, and verify a grant was not saved.
- Grant the microphone temporarily on supported Android versions. Verify speech and wake enrollment check permission again at capture. Revoke in Android Settings and verify typing remains available.

## Research preview and excerpt review

- Preview a public HTTPS HTML page and a plain-text document. Confirm the source shown matches the approved URL, the title is plain text, and the app opens the source only after the user reviews the handoff.
- Long-press and select a short range away from the top of the preview. Verify the editable draft contains that range. Narrow any selection over 2,000 characters and check that an existing draft is replaced only after confirmation.
- Try a redirect, a non-text response and a document beyond the 512 KiB fetch limit. Confirm the reader explains the result and offers a separately reviewed source handoff.
- Inspect the cloud consent and a staging payload. The consent can display the local source host, while the request text contains only the approved excerpt. A command-shaped excerpt stays in analysis mode.

## Emulator instrumentation

CI installs a development APK and a separately signed test APK on stable API 30, 36, 37 and 37.2 emulators plus a separate Android 18 Beta 2 smoke job. The beta job reports preview compatibility without blocking stable checks. The smoke script checks the running API for stable jobs and records the build ID for all images. The same development key signs both for each job. The script requires an emulator serial and confirms four scenarios through the installed app UI. The [verified navigation baseline](https://github.com/alphaframehq/phonei/actions/runs/52524951415) passed all four scenarios on both API 30 and API 36 after the test began waiting for settled UI after a revocation. The [first consolidated batch](https://github.com/alphaframehq/phonei/actions/runs/52526475474) also passed all five jobs, including the expanded routine editor on both emulator APIs. Review [current CI runs](https://github.com/alphaframehq/phonei/actions/workflows/verify.yml) for later changes.

1. Home, research and settings navigation.
2. Multilingual phrase entry and action review in Spanish, Hinglish, Hindi, Japanese and Arabic.
3. Real Android Settings launches, Allow once, Always allow, shared-text isolation and individual grant revocation.
4. Teaching a local Hindi routine with English and Spanish steps, rejecting unsupported edits, preserving a cancelled edit, editing and saving a valid step, recreating the Activity after a real Settings handoff, then checking the restored result card, confirming the step and stopping the routine, then reviewing reminder setup, replacement and cancel (including Android 13+ notification approval), rejecting a conflicting second route time, scheduling another route independently, canceling it without changing the first, and confirming canceled status after recreation.

[Opt-in process-death QA](OFFLINE-ROUTINES.md#opt-in-process-death-qa) exercises a real PID change only on a dedicated resettable emulator; it is not standard CI and has not executed an actual process kill yet.

Run the suite against a dedicated emulator with `ANDROID_SERIAL=emulator-5554 bash scripts/emulator-smoke.sh`. The script resets Phonei app data on that emulator. Build-only validation uses `bash scripts/emulator-smoke.sh --build-only`. Physical microphone, recognition accuracy, wake, web and live AI provider checks require separate environments.

Second batch [CI](https://github.com/alphaframehq/phonei/actions/runs/52528620501) passed 7/7 jobs, including both baseline API 30/36 recreation flows and separate representative UX/voice cases. See [evidence and visual findings](INSTALLED-UX-QA.md#second-batch-evidence--visual-follow-ups). Separate [installed UX and voice QA](INSTALLED-UX-QA.md) jobs exercise compact light and large-font dark configurations and permission/fallback paths without changing mandatory smoke cases. They collect synthetic screenshots and validated configuration metadata only. A missing on-device recognizer is recorded as capability unavailable; it is not wake or permission-path validation. Expanded profiles are optional. Inspect actual CI results and PNGs before claiming responsive UI acceptance.

API36 installed UX now also checks the Activity-only `assistant-entry` profile (synthetic cold and warm ACTION_ASSIST, payload isolation, draft preservation, settings handoff and unchanged role; no automatic recording or action). Physical gesture/default selection and screen-off/locked wake remain separate. See [assistant shortcut](ANDROID-ASSISTANT-SHORTCUT.md).

The routine smoke also exercises teach-by-doing through direct real supported handoffs, each fresh approval/result confirmation, naming the learned routine and cancellation. API36 installed UX additionally invokes the background-wake profile on a fresh dev app: permission deny/grant never arms by itself, explicit duration, actual foreground service presence/background/notification Stop if audio works, or a separately reported RUNTIME_UNAVAILABLE result. Neither is physical wake accuracy or screen-off proof.

### Eighth installed-run repair gate

The [original eighth run](https://github.com/alphaframehq/phonei/actions/runs/52538248604) passed six of eight jobs, including API30 routine/UX and the controlled reader. API36 baseline reported `Independent due times were not stored`; the reminder status string is also present in the underlying routine card, so reading a partial label before the correct route modal settled could select the wrong record. The repair scopes each due assertion to the exact visible route dialog, retains the independent due/cancel checks and requires settled modal/page transitions.

API36 compact dark, mic denial and one-time Stop profiles passed before the assistant profile failed its full-card margin guard: first Voice settings row bounds (36,217–684,397) began exactly at viewport top 217. The repair adds 4dp real top spacing to that screen; the existing complete-card/48dp/margin test and downstream assistant dialog/role assertions remain unchanged. Actual repair CI is required before asserting either defect resolved.

Separate installed `DevProviderSmoke` runs after the four normal scenarios on API30/API36, from cleared dev data. It verifies actual package debug flag, synthetic manual model/foreground enable, local reviewed command, exact provider/model/endpoint review and Cancel, pause clears and no persisted key; never Fetch/Test/Send or real provider network. The protocol suite supplies mocked request/response and DNS tests. The optional public Android voice-session profile requires a user-selected test role and records NOT_SELECTED_OR_UNSUPPORTED as unavailable, not a simulated success.

### Ninth installed-run repair gate

The [original ninth run](https://github.com/alphaframehq/phonei/actions/runs/52540961130) passed six of eight jobs; API30 routine/teaching and prior UX, reader and core/source/backend passed. API36 routine reached the new saved named teaching card with both reviewed step labels, but failed the off-screen top heading. The repair makes the scroll and exact route/card assertions explicit before further use. API36 compact/voice deny/one-time Stop/assistant profiles passed; hands-free listener failed to reach a truthful terminal or running state after consent. The repair records a fixed reason for each blocked start, checks settled dialog status and real foreground service, and emits only synthetic bounded lifecycle diagnostics on failure. Actual repair CI must establish the result; an unavailable recorder or blocked start is not proof that hands-free capture works. Physical wake accuracy, screen-off/locked operation and battery remain unverified.

The [ninth repair run](https://github.com/alphaframehq/phonei/actions/runs/52542908685) passed seven of eight jobs, including both actual teaching/reminder scenarios. API36 background wake showed all actual preflight permissions/training true and real foreground service state STARTING → LISTENING. The headless emulator was launched with `-noaudio`; the actual recorder then safely stopped with INPUT_SILENCED, so the Stop notification was gone before the UI test could click it. The tenth test distinguishes this observed start and real fail-closed silence stop from sustained capture and user notification Stop. A synthetic virtual-input/physical-device test must separately prove sustained audio and user Stop; no audio or permission-silence workaround is introduced.

The [tenth original installed run](https://github.com/alphaframehq/phonei/actions/runs/52546221057) passed source/core/gateway, reader and API30 UX. Both baseline jobs failed before developer QA because the test asked for internal enum name `Offline`, although the actual native dialog displays `Offline commands` and `Smart Auto`. Repair uses those actual presented labels and retains local arithmetic/conversion/intent review and privacy checks. The independent synthetic developer test now runs after a fresh app reset even if baseline fails, but both must pass for success. The API36 200% settings checkpoint failed to expose Permissions & privacy; the repair keeps the checkpoint and tests with fresh actual reachable geometry/scroll rather than relying on stale accessibility page scroll. App source, manifest and assets are unchanged in this test-only repair.
