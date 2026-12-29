# Phonei production release acceptance

This checklist describes required evidence; a checked source contract or debug
build alone is not a production-ready release.

## Combined candidate
- Preserve the redesigned native shortcuts, verified AI setup and atomic local
  privacy lifecycle from the reviewed app branch.
- Include bounded reader parsing, complete versioned language-cache validation,
  exclusion of private data from Android backup/transfer, and lost reminder-arm
  recovery. Exercise each synthetic suite in source verification and in the
  development packaging harness.
- Keep stable Android API 30, 36, 37 (17.0) and 37.2 smoke jobs required.
  Android 18 beta is separate, nonblocking preview evidence; record actual
  emulator API, full SDK version and codename.
- Run exact-candidate API 36 installed profiles with responsive and keyboard QA
  enabled: compact 320dp/200% font, expanded/tablet, landscape, the actual
  Android IME with visible editable input and navigation, plus voice lifecycle.
  Inspect screenshot metadata and required pass markers; failures remain failures.
- Controlled HTTPS reader evidence is main-only; source tests do not replace it.

## Remaining production gates
- Real incremental gateway/Android streaming, bounded ordered chunks, one terminal
  result, network cancellation, no stale output, and TTS that does not block text.
- Approved live provider setup/status, key safety and error handling. Debug
  provider fixtures never make live provider calls.
- Physical Android accessibility (including TalkBack), lock-screen/wake accuracy,
  battery impact, language and notification scheduling checks.
- Reviewed official native component tooling and locked dependencies; no
  assumption of Material 3 migration from screenshots alone.
- Reproducible unsigned production packages, separately controlled release signing,
  update compatibility, and installed signed release acceptance.
- Production TLS, MFA, authorization, shared cross-host quotas/revocation, backup
  restore and deployment verification before live platform rollout. Do not
  deploy on the basis of synthetic staging tests alone.

Record exact candidate commit, workflow run, required-job and profile outcomes,
artifact metadata and any unresolved release gate. Do not count a preview smoke
or source-only test as verified live behavior.

## Candidate streaming / release parity evidence
The next combined source includes the real bounded NDJSON gateway, Android
incremental transport, ordered queue, text segmenter, local TTS adapter and
content-free diagnostics. The development streaming option is explicitly
reviewed and debug-gated; it is not a production live-provider activation.

Local source verification includes a disposable HTTPS fixture that waits for
the first visible-projection event before releasing the remaining upstream
text, checks cancellation and rejects incomplete/trailing/ambiguous response
framing; the fixture is not installed-app or general real-network validation.
The actual Android SDK 36 type-check measures compilation only. Installed
Android stream/voice and physical accessibility tests remain separate gates.
The production parity policy and AGP guards have synthetic checks; do not run
a candidate AGP graph or claim official Material component migration without
the unresolved trust review. No signing or deployment is authorized here.

Prior combined CI run 52607706994 passed source and Android compilation but
failed installed API36 UX reentry and development-provider navigation, plus
the API37.2/preview teaching review visibility check. New navigation and
evidence repairs must pass the actual exact-candidate emulator matrix before
a main update.

## Following privacy/voice/routine candidate
Run 52610142354 passed installed stable Android 30, 36, 37 and 37.2
native baseline and developer-provider synthetic review. API36 UX passed
compact dark large-font, voice denial and the previously failing voice-once
reentry, then failed assistant-entry Voice Settings reachability before its
remaining responsive/keyboard profiles. This is not a release pass.
The shared destination readiness repair must pass on the exact new emulator run.

Local follow-up guards include memory-only gateway credential dialog and exact
active-bearer input/output suppression, Unicode speech draft validation and
interruption ownership, assistant/background lock-screen privacy boundaries and
fail-closed corrupt route/checkpoint storage. Pure composition and official
Android SDK36 type checks are not physical-device verification.

Optional manual API36 jobs exercise actual installed stream UI through disposable
loopback TLS with a synthetic provider and actual native speech callback
presentation (synthetic callbacks, no acoustic claim). QEMU and exact dev/debug
identity are required; missing recognition capability is a blocked/failing
result, not success. The stream test checks provisional text before release,
cancel/slot release and exactly-once final commit; it does not test TTS audio.

## Installed acceptance split
The next-batch push also runs the dedicated disposable API36 real TLS streaming
UI job and a separate 320dp/200%-font Hindi/Arabic/partial-cache fallback job;
this avoids hiding their evidence behind an earlier failure in the regular UX
sequence. The release and device trust stores are unchanged. Callback voice QA
remains explicit and blocked-capability is not a pass. The exact stream
lease-order backend repair and parser time-boundary correction have focused
and full synthetic/regression evidence; adaptive card visibility is measured
by actual screenshots and reachable controls, not policy tests alone.

## Capability and admission gates
Run 52611572967 progressed through assistant/background wake (emulator input
silenced is not acoustic success) and the normal 320dp/200%-font view, then
failed the real keyboard target-height requirement. Keep the full 48dp gate;
the clipped Send action is not a release pass.

Gateway capability evidence is an authenticated, bodyless read-only status,
bound to the current origin/revision and elapsed observation time. It is
configuration, not provider generation proof. Default public ingress remains
denied and no deployed service is implied. Do not silently change a reviewed
reply mode or fall back from an incomplete stream.
Admin write admission rechecks current session/CSRF and scope after body read;
session revocation requires recent explicit password reauthentication. Agent
audit lists are SQL-scoped before pagination and approvals recheck trusted
transaction time before decision/effect. These are tested local control-plane
boundaries. Actual browser CI and phishing-resistant MFA, production TLS,
operator authorization, deployment and external tenant isolation remain
distinct release gates. No real server credentials or provider key are needed
for the synthetic acceptance suite.

Exact run 52612267156's dedicated localized API36 job passed all three
320dp/200% profiles (Hindi LTR, complete synthetic Arabic RTL, incomplete Arabic
cache English/LTR fallback), with 3 screenshots and explicit mirrored-navigation,
exact-draft, research-cancel and tasks-return evidence for each.
Its first installed TLS streaming fixture run failed after APK installation
and synthetic fixture transfer; no valid success marker was observed.
It remains an unresolved installed test, even though local TLS tests pass.

## Native reentry and keyboard repair candidate
The new chat viewport accounts for only residual insets when Android has already
resized the window, reduces temporary chrome on cramped actual IME layouts, and
keeps the same focused editor/draft. The full 48dp action size, 100dp editor
width, non-overlap and actual visible IME geometry are still required; three
stable valid samples and numeric-only failure geometry guard the test.
The background wake QA closes only the shade it opened, requires known actual
app or launcher surface and verifies the same app process before/after a real
reentry. It does not mask a crash, skip a required Stop or claim acoustic success.
The streaming fixture accepts only exactly one fixed synthetic PASS marker
with instrumentation result -1 and successful adb, rejects duplicate/failure
markers, and never emits raw logs or credentials. The real stream gate remains
pending until a new installed job passes.

## Offline suggestion and installed restart/voice acceptance
Offline navigation suggestions require a narrow supported command cue and
matching known local domain; broad informational or mixed/negated queries
abstain rather than guessing an action. Suggestions are review-only heuristic
routing, not a learned offline AI model or permission to execute. Focused
calibration and existing parser/router suites pass.
Separate disposable next-batch API36 jobs exercise synthetic text injection into
the actual native speech callback presentation and actual installed corrupt
SharedPreferences/routine recovery across force-stop phases. These tests require
exact debug package and QEMU; no real phone actions, external provider,
notification delivery or alarm scheduling. Capability blocked, missing marker,
crash or failed phase is not a pass. Physical microphone accuracy, battery,
real lock-screen wake and reminder delivery remain separate.

## Reviewed reply mode and active revocation
The release streaming gate is still hard-disabled; explicit development fixture
streaming remains restricted to the exact debug package identity. A reviewed
reply captures origin/revision/operation/language/protocol; changes or credential
rejection do not retry, downgrade, or send another provider request automatically.
Read-only configured metadata is not live-provider health evidence. Active
admitted streams periodically verify authorization in bounded read-only storage;
revocation/rotation/expiry or storage failure closes the stream without refund
or retry. These are synthetic and local TLS checks, not production deployment.

Exact run 52613933164 diagnosed the installed stream failure at real gateway
setup, before proving actual provider output. The new fixture distinguishes
launcher, AI page, credential dialog, synthetic endpoint, masked token entry,
Save, actual checked toggle and return to Chat, requires zero AI calls before
review, and logs only fixed stage codes. The same run exposed a separate
transcript visibility regression after IME layout changes: latest shared
analysis-only/cancel message body was not visible on some newer emulators.
Do not count as a pass until native follow-scroll and actual responsive gates
are independently verified.

## Installed voice/routine evidence and transcript repair
Exact run 52614473620 passed installed API36 voice presentation (18 checks,
synthetic callbacks, acoustic accuracy explicitly unverified) and the guarded
corrupted-storage recovery job (all eight profiles, twenty separate installed
phases, actual force-stop/restart and final success). Those phases exercised
synthetic app state only; physical speech recognition and alarm delivery remain
unverified.

The focused transcript repair follows the latest turn after actual content/IME
layout rather than performing a pre-layout focus-changing fullScroll. Explicit
user browsing pauses the bounded native follow policy. The shared analysis
boundary stays visible during cramped editing, and actual 48dp action/visible
message-body tests remain unchanged. Policy and SDK compilation pass; the
shared-text and cancellation visibility regression requires exact new installed
baseline, responsive and keyboard evidence before a main update.

## Verified installed TLS streaming and admin read navigation
Exact run 52615334918 installed stream job passed its synthetic loopback fixture:
real TLS, first visible prefix before upstream release, cancellation observed
upstream, exact final commit and fresh request after slot release (three gateway
calls, instrumentation -1). TTS was explicitly NOT_TESTED, and live commercial
provider access remains unverified. Separate native stability/IME gates must
still pass on the exact release candidate.

Admin frontend protects session/view ownership against delayed successful or
unauthorized reads, commits pagination only on success, and restores keyboard
focus after refresh, locale rerender and revoke modal closure. Twelve local Node
contract/DOM tests pass. Actual local-only Chromium acceptance for the new
read/navigation fixture remains a required CI gate. No real admin user records
or operations were accessed.
