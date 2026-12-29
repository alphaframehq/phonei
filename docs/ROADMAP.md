# Phonei — Android-first implementation roadmap

Product decisions: cloud AI default with explicit data-sharing control; optional local inference; basic commands and learned skills offline; voice and wake phrase at the foundation; browser, memory, app interactions and final execution on the device. Server only handles AI routing, reasoning, analysis, main replies and supporting auth/usage. No default weather/search service APIs. Support different Android brands and memory/OS tiers through runtime capabilities. iOS, Android Auto and CarPlay are deferred.

| Phase | Deliverable | Status |
|---|---|---|
| 0 | Reproducible build, separate Play/Direct debug packages, source and tests | Initial validated builds |
| 1 | Chat, six categories, adaptive language, local wake word from start | Chat/settings and one-shot speech wake experiment built; dedicated keyword model and tests pending |
| 2 | AI gateway, dynamic model routing and analysis | Staging client/gateway built with mock tests; deployment, real provider and production sessions pending |
| 3 | Independent action validation, device/native integrations | Initial intents and review flow built; contacts and broader integrations pending |
| 4 | Phone-side browser research | Search/URL/map/weather handoff and share-text analysis built; permitted-page extraction/browser agent pending |
| 5 | Voice and assistant role | One-shot STT/TTS code built; physical language accuracy, wake detector, assistant role, supported background/screen-off tests pending |
| 6 | Advanced automation | Research track; approved device capabilities and user-enable flows only. No bypass of OS safeguards or financial restrictions |
| 7 | Adaptive language, private memory and corrections | Explicit aliases, optional history and device diagnostics built; semantic learning and memory controls expansion pending |
| 8 | Verified offline skills, scheduling, teach-by-demonstration | Initial 1–5 step safe routines built; automatic learning, recovery, timers/triggers pending |
| 9 | Optional local models, mini expert routing and versioned packs | Pending runtime, signed data-pack download/recovery and device benchmarks |
| 10 | Privacy-preserving collective learning | Pending explicit opt-in, minimal aggregated feedback, poisoning defense, training and evaluation, controlled signed rollout |
| 11 | Security, cross-device optimization, store release | Pending physical matrix, CI, privacy/reporting requirements, repeatable build and signed distribution |

Keep product UI focused. Features without implementation cannot be shown as working. The user controls sensitive handoffs and system permission decisions. AI output, browser text and feedback are untrusted inputs. Learned workflows and expert packs are data, cannot change executable code, safety rules or OS permissions. Personal memory stays on-device; collective training needs separate opt-in. No financial automation. Avoid hidden recording or automatic privileged shell operations. Do not advertise banking-block bypass. Device compatibility and Play eligibility must be checked against actual platform policies before release.

The earlier implementation-prompt document remains historical research. Privileged setup and security-sensitive suggestions in it are not part of this milestone.

## Next milestone gates
1. Evaluate a dedicated offline Hey Phonei keyword model and licensing, with false acceptance/rejection, CPU/RAM, audio privacy and user-controlled microphone session tests. Foreground test before background/lock support. Device restrictions and user consent determine availability.
2. Connect a real developer-controlled AI server and verify English/Hindi/Hinglish responses, timeout, cost limits and consent. Replace staging shared token with revocable guest sessions for a public beta.
3. Expand the on-device browser to permitted, user-selected sources with visible handoff on login/CAPTCHA/unsupported content. No generic hidden scraping dependency.
4. Expand local semantic routes only with safe typed actions, explicit approval, verified results and regression tests.
5. Build optional signed data packs and expert adapter lifecycle. Train only with consented, filtered data; never auto-promote a model without passing evaluation.

CI and release: batch related changes; do not flood pull requests. Protect release signing keys. Publish only validated release claims and preserve independent backups.
