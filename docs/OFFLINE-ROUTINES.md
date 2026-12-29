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

The Android emulator test rotates and recreates the Activity after a real Settings handoff, then checks the recovered result card. Deterministic tests cover stale run/revision, duplicate transitions, invalid data, and unknown-outcome no-replay. Physical device process-kill, lock and storage failure tests remain necessary. Automatic routine scheduling and background command execution are not implemented; notification-only reminders are described below.

## Notification-only reminders

In **Automate my tasks**, open **Routine reminder** on a saved phrase. Choose 15 minutes, 1 hour or 24 hours; one reminder is active across Phonei. If Android asks for notification permission, grant it if wanted, then reopen the reminder and choose a time again. Permission alone does not schedule anything. You can replace or cancel the reminder from the same card, or cancel the old routine's reminder before choosing a different routine.

Phonei requests an inexact Android alarm with a ten-minute delivery window; battery optimization and device state can delay it further. Reboot or force-stop can cancel the alarm. A saved due time is not proof that Android still has it registered; no automatic rearm is attempted. Changing or deleting a route invalidates and cancels its reminder. An expired reminder is not sent. The notification is generic, hides routine details on the lock screen and only opens Phonei. It never opens another app, runs a command, or grants an approval. Review any routine manually.

The model validates due times and checks a fresh generation and local route revision before claiming a notification once. The Android adapter writes the claim before posting, checks permission and channel at setup and delivery, and records a post request rather than claiming successful display. An interrupted claim is uncertain and is not retried automatically.

Verification: deterministic tests cover stale and repeated deliveries, cancellation, expiry, time conversion, permission denial and process-restored claims. The installed smoke test exercises explicit schedule, API 33+ notification denial/grant with no automatic setup, replacement, and cancellation before the deadline. Before release, on a dedicated emulator and physical device, let a real test reminder fire, try channel denial, edit/delete the phrase before the scheduled time, and verify generic notification content and that tapping never dispatches a routine. Verify delayed delivery, reboot/force-stop behavior and notification absence after cancellation. No exact-alarm permission, reboot receiver, or background command execution is included.

See [Android alarm scheduling guidance](https://developer.android.com/develop/background-work/services/alarms), [notification permission](https://developer.android.com/develop/ui/views/notifications/notification-permission), and [Android 15 stopped-state behavior](https://developer.android.com/about/versions/15/behavior-changes-all).
