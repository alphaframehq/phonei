# Phonei offline routines

Create and edit routines on the phone. Saving only changes the local definition. It never starts a routine, opens another app, sends a request to AI, or grants a permission.

## Teach a phrase

1. Open **Automate my tasks → Teach a command**.
2. Enter a custom phrase such as **Focus setup**. Choose a phrase that is not already saved or a built-in command.
3. Add up to five supported commands on separate lines or separated by semicolons. For example:

   Open Wi-Fi settings
   Abre los ajustes

4. Tap **Save**. An unsupported command, duplicate phrase, or more than five steps will not change existing routines.

## Edit and run

- In **Automate my tasks**, tap **Edit steps** on a saved routine. You can also open **Settings → Action engine →** the saved phrase **→ Edit steps**.
- Change, add, remove, or reorder the steps, then tap **Save**. The trigger phrase stays the same. **Cancel** leaves the saved version untouched. Finish or stop an active routine before editing.
- Tap **Review routine** to put the phrase in the chat composer. Send it to see the routine. Review and explicitly allow each action; confirm the result after returning to Phonei to advance. A single-command phrase goes to its one-action review instead.
- If a compatible app is unavailable, review the pending step again or stop the routine. If an action opens but the result fails, choose **Step failed · stop**. Phonei does not skip or automatically replay a step. If reopened, the saved review marker shows either the next review or a check of the previous result. Confirm only what you verified in the other app, or stop. Starting a new routine starts at step one; check for already-completed effects before restarting.

## Verification and limits

Run the repository's source verification with **bash check.sh**. New deterministic assertions cover normalized duplicates, rejecting unsupported steps, mixed-language updates, offline review without reusable approval, stale edits, and the 100-phrase cap. The editor uses Phonei's local storage and the same validation as Teach. Android's [offline-first architecture guide](https://developer.android.com/topic/architecture/data-layer/offline-first) explains the local source-of-truth approach.

The Android emulator smoke suite exercises teaching, cancelling an edit, rejecting an unsafe edit, saving a valid change, and observing the new step in chat before allowing it. On a physical test device, also try reordering steps, reopening the app after saving, and editing with larger type or an RTL locale. Background triggers and automatic recovery are not part of this update.

## Recovery after reopening

A local, versioned checkpoint now stores opaque run/route IDs, the route revision, step number, and a review-required or outcome-unknown state. It contains no command text, approvals, or result data. No run is scheduled or automatically executed. The current routine remains subject to foreground/unlocked checks and explicit per-action approval.

If interrupted before approval, the app offers the same step for review. If interrupted after approving an external handoff, verify the result yourself and choose success to continue or failure/stop. Phonei will not automatically repeat an alarm, timer, or other action. Choosing a new chat or stopping clears the marker. Edits and deletions are blocked while a run is active, and a checkpoint is discarded if its local route ID or revision no longer matches. A storage write failure stops further dispatch; if a marker appears again after reopening, check the previous result and stop or confirm explicitly.

The Android emulator test rotates and recreates the Activity after a real Settings handoff, then checks the recovered result card. Deterministic tests cover stale run/revision, duplicate transitions, invalid data, and unknown-outcome no-replay. Physical device process-kill, lock and storage failure tests remain necessary. Scheduled notification triggers and background execution are not implemented.

## Notification-only reminders

In **Automate my tasks**, open **Routine reminder** on a saved phrase and choose a relative time. Each saved routine can have one reminder; up to eight are active and 32 records are stored. The card shows its own reminder status. If Android asks for notification permission, grant it if wanted, then reopen the reminder and choose a time again. Permission alone never schedules anything. Replace or cancel a reminder from its own card; this does not change other routines' reminders. If requested times are within the nominal ten-minute scheduling window, Phonei rejects the new request and asks you to choose another time. Android can still delay notifications and deliver them together. Use **Forget reminder record** on terminal reminders to release record capacity.

Phonei requests an inexact Android alarm with a ten-minute delivery window; battery optimization and device state can delay it further. Reboot or force-stop can cancel the alarm. A saved due time is not proof that Android still has it registered; no automatic rearm is attempted. Changing or deleting a route invalidates and cancels its reminder. An expired reminder is not sent. The notification is generic, hides routine details on the lock screen and only opens Phonei. It never opens another app, runs a command, or grants an approval. Review any routine manually.

The model validates due times and checks a fresh generation and local route revision before claiming a notification once. The Android adapter writes the claim before posting, checks permission and channel at setup and delivery, and records a post request rather than claiming successful display. An interrupted claim is uncertain and is not retried automatically.

Verification: deterministic tests cover stale and repeated deliveries, cancellation, expiry, time conversion, permission denial and process-restored claims. The installed smoke test exercises explicit schedule, API 33+ notification denial/grant with no automatic setup, replacement, two independent requested times, nominal overlap rejection, and cancellation without changing the other reminder, including retained cancellation status after Activity recreation. Before release, on a dedicated emulator and physical device, let a real test reminder fire, try channel denial, edit/delete the phrase before the scheduled time, and verify generic notification content and that tapping never dispatches a routine. Verify delayed delivery, reboot/force-stop behavior and notification absence after cancellation. No exact-alarm permission, reboot receiver, or background command execution is included.

See [Android alarm scheduling guidance](https://developer.android.com/develop/background-work/services/alarms), [notification permission](https://developer.android.com/develop/ui/views/notifications/notification-permission), and [Android 15 stopped-state behavior](https://developer.android.com/about/versions/15/behavior-changes-all).

## Opt-in process-death QA

Standard CI verifies Activity recreation after an approved native Settings handoff. The separate host test checks real process death on a **dedicated test emulator** with the development package already installed, an unlocked screen and English app/device labels. It is intentionally not part of standard CI. It clears only the development Phonei app's data; never run it on a device containing valued data.

    ANDROID_SERIAL=emulator-5554 PHONEI_RECOVERY_TEST_RESET=1 python3 tests/emulator/recovery_process_death.py

The test teaches a synthetic phrase for Settings and calculator, explicitly approves Settings, backgrounds Phonei, uses Android's ordinary background process kill and verifies the prior PID has disappeared. Launching Phonei must produce a new PID with a restored **check result or stop** card and no automatic app launch or repeated review. Choose **Step failed · stop**; kill and reopen again; the checkpoint must not reappear. The calculator is never approved or opened. If Android refuses to kill the background process or the UI does not match, the test fails rather than force-stopping or bypassing review.

For manual reproduction, use a fresh dedicated development installation; teach a two-step Settings/calculator phrase, send it for review, then explicitly allow only Settings. Press Home while Settings is open. Record the Phonei PID with adb shell pidof com.phonei.app.dev, run adb shell am kill com.phonei.app.dev, verify the PID is gone, and launch Phonei manually. Check that the result/stop card appears, no screen opens automatically, and stopping survives another background kill/new process. A failed kill is not a passing process-death test. Do not test by creating real alarms or timers. Process-kill, lock and storage-failure acceptance on representative physical devices remain separate.

## Multi-reminder beta storage and planning

The planner and ledger now back the Android reminder controls. Each route has a distinct immutable delivery generation, with up to eight active and 32 stored records. A valid older single-reminder marker is imported once on access without rearming or changing its generation. The proposal is invalid if its current collection or route revision changes before confirmation, or if notification permission is disabled or the due time has passed. Android delays can still overlap notifications; the nominal-window check does not promise delivery spacing. If the ledger is unreadable, reminders cannot deliver and route edits are blocked until you explicitly reset invalid reminder data. Reset removes only reminder records, not routines, and does not rearm anything.

Run the standalone Java fixture without Android or notification actions:

    out=$(mktemp -d)
    javac -d "$out" src/com/phonei/app/RoutineReminder.java src/com/phonei/app/RoutineReminderBook.java tests/routines/RoutineReminderBookTest.java
    java -cp "$out" com.phonei.app.RoutineReminderBookTest
    rm -rf "$out"

The app validates all current route revisions and atomically persists confirmed proposals before replacing exact old platform tokens. The app never executes a routine in the background. Both planner and ledger fixtures run during source verification.

The local collection uses a versioned canonical ledger and explicit compare-and-swap proposals. Decode requires the authoritative current route IDs/revisions; duplicate records, malformed encodings, stale routes, and noncanonical order fail closed. Planned scheduling/cancellation, delivery claim/completion, and route edit/delete each produce a new ledger revision and exact expected prior wire and route-map state. The Android adapter commits both atomically before platform effects. The codec never contains phrases, commands, approval flags, or a live notification-post permit; a restored claim cannot be completed as though it were live.

    out=$(mktemp -d)
    javac -d "$out" src/com/phonei/app/RoutineReminder.java src/com/phonei/app/RoutineReminderBook.java src/com/phonei/app/RoutineReminderLedger.java tests/routines/RoutineReminderBookTest.java tests/routines/RoutineReminderLedgerTest.java
    java -cp "$out" com.phonei.app.RoutineReminderBookTest
    java -cp "$out" com.phonei.app.RoutineReminderLedgerTest
    rm -rf "$out"

An optional dedicated emulator job may use the host process-death command documented above after installing the development package with its normal test build. Keep the reset guard and do not include it in ordinary CI until a real dedicated-emulator execution is verified.

## Teach by doing (local beta)

Open **Automate my tasks → Teach by doing → Start teaching**. Phonei shows a visible teaching card and the count of confirmed steps. Send a supported direct local command in Phonei. Each teaching action opens its usual Android review and requires **Allow once**, even if a direct-action approval was previously saved. In the other app, check the result yourself, then return to Phonei and choose **Action worked · record step** or **Action failed · skip step**. Only explicitly confirmed successful actions enter the draft.

This beta accepts supported local Settings, calculator, camera-opening, timer and alarm intents, using canonical typed action labels and bounded numeric parameters. It excludes external web/search/weather/map requests, calls, SMS, AI requests, learned aliases, shared text and arbitrary multi-action phrases. It does not monitor another app, inspect screen contents, collect sensitive text or contact data, or record a raw command. Phonei does not infer success from an Android launch. Any live alarm/timer is only opened after your separate explicit review; recording it does not create another alarm/timer.

Choose **Stop and review** to keep the confirmed steps and discard any unconfirmed action. At five confirmed steps the draft automatically enters review, not execution or save. You can resume recording if fewer than five are present, or **Review and save teaching** to inspect and edit the one-to-five canonical commands, enter a new safe phrase, and explicitly save. Manual edits are not evidence of a performed action: all saved routine steps are freshly reviewed on future runs. **Discard teaching** removes the memory-only draft. Unsaved teaching is not persisted across Activity recreation/process death; any previous action may already have affected the other app, so check it yourself before starting again.

Verification covers state transitions, allowlisted canonicalization, timing bounds (no live timing actions), failed/unconfirmed steps, five-step cap, local save, discard and recreation. The installed smoke test uses only safe Settings handoffs to verify no reuse of a saved direct approval, confirmed-step count, review/edit save, later per-step approval, discard, and no replay after rotation. No accessibility service, screen scraping, background automation or external app capture is added.

## Plan multiple actions (one-time beta)

Open **Automate my tasks → Plan multiple actions**. Enter one to five separately supported exact local commands, with unused fields blank at the end. Do not paste semicolon-separated or compound requests. For example enter **Open settings** in the first field and **Open calculator** in the second. Review the canonical ordered preview, edit it if needed, and choose **Start one-time run**.

The plan is only a local memory draft. Starting does not open an app or approve a step. Each step requires a fresh explicit action review and **Allow once** even when an ordinary direct-action approval was saved. After returning from the other app, verify the result yourself and confirm success to advance, or stop. Known launch failure returns to review, never automatic retry. Reopening/recreating the Activity discards an unsaved plan without replay; check whether the previous Android action produced an effect before starting again.

Only the same bounded local command subset as Teach by doing is allowed, excluding arbitrary text, shared content, network/data actions, inferred compounds, calls, SMS and external app observation. The plan creates no background tasks, grant changes, or learned preference records. If you explicitly choose **Save as routine**, enter a new safe phrase to create a normal local saved routine using the existing validation. Saving does not execute anything.

Deterministic fixtures validate bounded separate input fields, canonical commands, immutable preview, result-gated one-time workflow and cancellation, and preserve the saved multi-step recovery rules. Installed tests preview/edit a synthetic Settings/Wi-Fi plan, require a fresh review for the approved Settings handoff, stop before the second action, verify a recreated unsaved plan is gone, and verify explicit save of a calculator phrase still asks for review. No real timed actions are used.


## Check routine readiness (dry run)

In **Automate my tasks**, choose **Check routine readiness** on a saved phrase. Phonei parses the current ordered one-to-five step definition, checks whether Android can show a compatible intent handler, and flags duplicated actions and actual-run effects (alarms/timers, camera, weather search). The report is read-only and only has **Close**. It never launches an activity, schedules a timer, reads the camera, queries the internet, grants an approval, opens a checkpoint, records success/feedback, or updates the saved routine. You must separately select **Review routine**, send the phrase, approve the real action, and confirm its result. Do not treat a visible handler as proof of a successful action.

A report is tied to the current local definition and revision. Old definitions without a revision can be checked without creating metadata. A missing handler is deliberately called **No compatible handler visible**, not an assertion that the app is absent: Android package visibility and OEM behavior affect resolver results, and permissions and device state may change. Phonei does not request broader app inventory visibility. See [Android package visibility guidance](https://developer.android.com/training/package-visibility/use-cases). This is a preflight, not a real-device execution test; no live alarm, timer, camera or weather search runs during readiness. Actual Android handoffs still require the normal approval policy and may fail.

The source test covers ordered canonical probes, typed effect warnings, duplicate timing parameters, resolver failure, malformed and disallowed definitions, immutable report/stale revision, and zero probes on invalid routines. The installed smoke scenario checks a saved Settings routine's report, duplicate warning, no approval buttons, and then independently starts its normal reviewed run. Source verification does not prove installed emulator or hardware behavior.
