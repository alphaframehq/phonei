# Phonei — Android-first implementation roadmap

Product decisions: cloud AI default with explicit data-sharing control; optional local inference; basic commands and learned skills offline; voice and wake phrase at the foundation; browser, memory, app interactions and final execution on the device. Server only handles AI routing, reasoning, analysis, main replies and supporting auth/usage. No default weather/search service APIs. Support different Android brands and memory/OS tiers through runtime capabilities. iOS, Android Auto and CarPlay are deferred.

| Phase | Deliverable | Status |
|---|---|---|
| 0 | Reproducible build, separate Play/Direct debug packages, source and tests | Initial validated builds |
| 1 | Chat, six categories, adaptive language, local wake word from start | Chat/settings, multilingual preference engine, versioned UI packs and foreground personal wake prototype built; production validation pending |
| 2 | AI gateway, dynamic model routing and analysis | Staging client/gateway built. Opt-in installation sessions and durable SQLite budgets are staged; deployment, real provider and production enrollment pending |
| 3 | Independent action validation, device/native integrations | Expanded native settings intents, recovery and revocable action approvals built. Broader integrations and device checks pending |
| 4 | Phone-side browser research | Search, URL, map and weather handoffs. Public page previews show the source URL and support analysis of a selected excerpt. Live device checks pending. |
| 5 | Voice and assistant role | One-shot STT/TTS code built; foreground acoustic template detector and partial audio-read regression checks built; physical language/keyword accuracy, assistant role, background/screen-off pending |
| 6 | Advanced automation | Research track; approved device capabilities and user-enable flows only. No bypass of OS safeguards or financial restrictions |
| 7 | Adaptive language, private memory and corrections | Explicit aliases, local language/action preference learning, similarity-based route suggestions, failure suppression and optional history built; broader semantic learning pending |
| 8 | Verified offline skills, scheduling, teach-by-demonstration | Initial 1–5 step safe routines and local result feedback built; automatic learning, recovery, timers/triggers pending |
| 9 | Optional local models, mini expert routing and versioned packs | Fixed catalog UI data packs cache offline; local model runtime, signed expert pack lifecycle and benchmarks pending |
| 10 | Privacy-preserving collective learning | Pending explicit opt-in, minimal aggregated feedback, poisoning defense, training and evaluation, controlled signed rollout |
| 11 | Security, cross-device optimization, store release | Emulator matrix in CI. Physical devices, privacy/reporting, release signing and distribution pending |

Keep product UI focused. Features without implementation cannot be shown as working. The user controls sensitive handoffs and system permission decisions. AI output, browser text and feedback are untrusted inputs. Learned workflows and expert packs are data, cannot change executable code, safety rules or OS permissions. Personal memory stays on-device; collective training needs separate opt-in. No financial automation. Avoid hidden recording or automatic privileged shell operations. Do not advertise banking-block bypass. Device compatibility and Play eligibility must be checked against actual platform policies before release.

The earlier implementation-prompt document remains historical research. Privileged setup and security-sensitive suggestions in it are not part of this milestone.

## Current integration checkpoint

- The [navigation fix](https://github.com/alphaframehq/phonei/commit/dea0b8e242f7717f03cbdf3192fd2d101b3b707e) passed [all jobs](https://github.com/alphaframehq/phonei/actions/runs/52524951415), including four installed-app flows on both API 30 and API 36.
- The [first consolidated batch](https://github.com/alphaframehq/phonei/commit/8784a73421e72c6b72602e94247121b3c09ad222) completed [all five CI jobs](https://github.com/alphaframehq/phonei/actions/runs/52526475474) including four Android UI scenarios on each of API 30 and API 36. It adds foreground wake audio handling, origin-bound installation credentials, strict reader decoding, language routing and an offline routine editor. These do not imply physical microphone verification, live provider readiness or an APK release. See [onboarding and client setup](GETTING-STARTED.md), the [wake verification note](FOREGROUND-WAKE.md) and [private session setup](../backend/README.md#revocable-installation-sessions-opt-in-staging).

- The [second consolidated batch](https://github.com/alphaframehq/phonei/commit/1f47a1d43b2b777c26ad93ea706f522b0d971965) passed [all seven CI jobs](https://github.com/alphaframehq/phonei/actions/runs/52528620501), including baseline recreation and separate actual responsive/voice profiles. It adds explicit 1–10 number-word timer parsing, foreground routine checkpoint and explicit recovery review, initial reader DNS-candidate screening, paired Unicode-aware sensitive-text guards on client and server, and [planned admin/VPS architecture](ADMIN-PANEL-PLAN.md). Recovery is wired without automatic replay; emulator recreation passed; physical interruption tests remain pending. The DNS-to-socket transport gate is addressed in the next wave with synthetic routed-client checks; real Android HTTPS and admin implementation remain pending. Keep `main` source-only; no release package or deployment follows from these changes.

- Third wave stages [explicit upstream provider protocol profiles](../backend/README.md#provider-protocol-profiles-explicit-operator-choice) and a [notification-only reminder model](OFFLINE-ROUTINES.md#notification-only-reminder-foundation-not-yet-available-in-the-app). The wave also adds authenticated read-only session status and disabled-by-default operator-managed staging invites, explicit-stop one-shot voice lifecycle guards, offline speech capability model, learned alias hardening, language preference refinements, fixed ES/FR/PT number-word timer patterns and the pinned direct reader transport. Real Android HTTPS, physical microphone tests, live provider calls and admin hosting remain pending. No actual notification scheduling is included.

- Fourth wave stages broader native locale phrases, reversible local preference correction model, German/Indonesian word timers, pure service-pool/patch preview policy, a reader packaging inventory + separately controlled installed-app QA, explicit offline voice language checks, screenshot-driven contrast/large-font fixes, and notification-only Android reminder setup. No background command execution or automatic voice downloads. Pure modules do not mean runtime provider pool or automatic configuration patching, and no live reader fixture has been run yet.

- Fifth wave stages fixed Japanese/Arabic number-word timer phrases, pure typed Admin approval decisions, the OpenAPI and loopback contract checks, ambiguous HTTP header rejection, SHA-pinned CI action releases, and opt-in actual process-death recovery QA. Admin execution, production authority, authentication/persistence, deployment and real PID recovery still have separate gates; a pure model is not an implemented Admin Agent.

- Sixth wave stages additional native-digit timer phrases, bounded gateway body-read deadlines, pure Android onboarding and multi-reminder book/ledger, explicit origin-bound session status UI, operator plan updates (Hindi/English only, progressive minimal UI and access controls), expanded/capability QA opt-in, a conservative reader preview/sanitization boundary and a controlled positive+unsupported reader fixture. These models are not runtime onboarding, live Admin execution or multi-reminder scheduling. Prior [startup repair](https://github.com/alphaframehq/phonei/commit/324233caf518af4dabfbd27931e4616c463edd85) passed [all eight jobs](https://github.com/alphaframehq/phonei/actions/runs/52533965019); see [actual evidence](INSTALLED-UX-QA.md#verified-startup-repair-and-visual-comparison) for remaining dark first-frame gesture contrast.

- Seventh feature group adds explicit one-time Android invitation activation and more fixed Gujarati/Punjabi number grammar. The invitation is reviewed for its configured HTTPS origin, with a protected input and memory-only result. No automatic redeem/retry or public signup. Mock HTTPS and device source checks are separate from still-pending live operator issuance, hosting and end-to-end device activation.

- Eighth feature group stages notification-only per-route reminders with atomic durable records and separate cancellation, plus an exported Activity-only Android assistant shortcut. The assistant action opens the composer, ignores all untrusted intent payload, does not change the role or record. Installed tests target multi-reminder UI and synthetic implicit/explicit assistant entry; actual timed delivery, physical gestures and screen-off/locked wake remain unverified. Admin console work is a distinct vertical slice, not deployed.

- Ninth app feature group adds the public, explicitly started microphone foreground wake listener with visible stop notification, and local teach-by-doing steps that record only successful reviewed handoffs. Installed QA checks permission re-tap, service state and Stop (or an honest recorder-unavailable result) and reviewed teaching steps. Physical phrase accuracy, screen-off/lock behavior, actual system assistant session speech and optional offline AI/model runtime are distinct remaining acceptance gates; no hidden always-on DSP or automatic execution.

- App beta wave adds actual bounded offline local skills and intent proposals, a separately gated development-only model/API tester with dynamic supported model catalog and memory-only credential, plus public API31+ Android-managed assistant voice session. Real provider requests need the user's own trusted restricted test key and per-request approval; mock and installed no-network tests are not live interoperability. Actual selected-role speech, physical speaker/noise accuracy, trained keyword artifact, timed reminders and general local chat model remain distinct acceptance gates.

## Upcoming delivery sequence

| Batch | Work and acceptance criteria |
|---|---|
| 1. Device and approval verification | Cover Allow once, Always allow, individual revoke, reset, lock and unavailable apps on representative Android devices. Test temporary microphone grants and permission denial. |
| 2. Phone-side research | Validate page previews, source links, selected excerpts and per-request cloud review on Android. Validate the [reader transport implementation](RESEARCH-READER.md#implemented-transport-and-reproducible-dependency-staging) on actual Android before release; expand permitted static page coverage using the phone connection. |
| 3. AI gateway and sessions | Verify real English, Hindi and Hinglish responses. Validate opt-in per-install revocable sessions, durable quotas, token isolation and timeout handling on private HTTPS staging before public beta. Follow the [admin architecture plan](ADMIN-PANEL-PLAN.md) for an authenticated operator UI, one-VPS baseline, replica-ready services and shared durable state; no deployment in this batch. |
| 4. Voice and wake | Measure foreground wake accuracy, CPU, battery and on-device language availability. Evaluate Android assistant role and supported background modes after foreground verification. |
| 5. Routines and recovery | Verify local routine editing on hardware; add test runs and step recovery. Evaluate scoped approval for each new capability before adding triggers. |
| 6. Offline intelligence | Evaluate model size, latency and memory tiers. Add versioned local expert packs with rollback and regression checks. |
| 7. Collective learning and release | Validate separate opt-in, minimized feedback, rollout controls, cross-device testing and release signing. |

## Approval policy in the current source

| Capability | Approval |
|---|---|
| Direct commands that open supported Android settings screens or the calculator | Allow once or Always allow for the specific action. Saved grants are local and revocable individually or together. |
| Alarms, timers, camera, dialer, SMS, web, maps, search, page reading and cloud sends | Approval for each request. A web fallback has its own review with the provider and query. |
| Learned aliases, route suggestions and routines | Review per action. Routines also require result confirmation before proceeding. |
| Microphone | Android runtime permission. Check before recognition and enrollment capture. Android 11+ offers Only this time when requesting microphone permission. [Android runtime permissions](https://developer.android.com/training/permissions/requesting) |

CI and release: batch related changes; do not flood pull requests. Protect release signing keys. Publish only validated release claims and preserve independent backups.

## UX and source-architecture gate
Second-batch visual inspection found dark initial Home system icons, dark URL dialog hint contrast and large-font research placeholder truncation. Keep these as known UI defects pending the next design correction; see [installed UX QA](INSTALLED-UX-QA.md).
Before further packaged builds, review the restored visual direction and real-device layout/interaction tests. See [UX research and architecture](UX-ARCHITECTURE.md). The existing APK is not replaced. New feature groups should plug into typed local/cloud decisions and reviewed handoffs rather than adding all UI/execution logic back into the Activity.

### Separate private admin milestone

Private loopback Admin UI and deterministic typed Admin Agent beta staged independently of the verified Android dev APK. Named operator authentication/roles, redacted dashboard and sessions, explicit recent-auth revoke and scoped proposal/approval/execute/audit; English/Hindi only. Verified [private staging branch CI #52553589800](https://github.com/alphaframehq/phonei/actions/runs/52553589800): 2/2 jobs green, 120 backend tests, 8 Node tests, 6 infrastructure tests and 2 actual synthetic Chrome browser flows. This is not production or live LLM/provider acceptance. Inert one-VPS build/backup/liveness validation templates do not deploy, open a public listener, provision credentials or access real accounts/provider. Production MFA/TLS, tenant/replica security, live provider/Agent model, complete admin capability catalog, signed model updates, rollout and audit/backup migration remain gates. See [admin setup](../backend/admin/README.md), [admin plan](ADMIN-PANEL-PLAN.md) and [private staging infrastructure](VPS-STAGING-INFRA.md).
