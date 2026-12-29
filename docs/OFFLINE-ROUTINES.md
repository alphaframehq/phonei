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
- If a compatible app is unavailable, review the pending step again or stop the routine. If an action opens but the result fails, choose **Step failed · stop**. Phonei does not skip, automatically replay, or restore a running routine after recreation. Starting again starts at step one, so check the other app for any already-completed effects before restarting.

## Verification and limits

Run the repository's source verification with **bash check.sh**. New deterministic assertions cover normalized duplicates, rejecting unsupported steps, mixed-language updates, offline review without reusable approval, stale edits, and the 100-phrase cap. The editor uses Phonei's local storage and the same validation as Teach. Android's [offline-first architecture guide](https://developer.android.com/topic/architecture/data-layer/offline-first) explains the local source-of-truth approach.

The Android emulator smoke suite exercises teaching, cancelling an edit, rejecting an unsafe edit, saving a valid change, and observing the new step in chat before allowing it. On a physical test device, also try reordering steps, reopening the app after saving, and editing with larger type or an RTL locale. Background triggers and automatic recovery are not part of this update.

## Recovery checkpoint foundation

The local checkpoint codec is not wired into the app yet. A running routine still stops when Phonei is recreated. The versioned record contains opaque run and route IDs, the current local route revision, a step number, and either **review required** or **outcome unknown**. It contains no command text, saved approval, result data, or permission grant.

Before wiring recovery into the Android flow, persist the **outcome unknown** marker before any external handoff. After reopening, an uncertain step must ask the person to check the other app or stop, never replay automatically. Restoring a marker requires the same current route ID and revision and a valid step number; changing or deleting the route invalidates it. No resume action should execute until Phonei is foregrounded and unlocked, and per-action review and result confirmation still apply. Check recreation before review, after launch, and after confirmation on Android before enabling recovery.
