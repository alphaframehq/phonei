# Foreground one-shot voice session

Phonei uses Android's installed on-device recognizer if available, never a network-recognition fallback. Tap **Speak** or use the untrained **Hey Phonei** one-shot test from Home. If Android requests permission, granting it does not start a recognizer: tap the desired button again. A recognized command is appended to the editable composer, not submitted automatically.

A session now owns a distinct generation token. Stopping, navigating, pausing, receiving the protected screen-off broadcast, or starting another session invalidates that token. The screen-off receiver is context-registered only while resumed; on Android 13+ it is registered non-exported. A capture can start only when the Home screen is resumed, interactive and unlocked, microphone access and local recognizer are available, and the screen-off guard is registered. Shared analysis-only drafts do not accept voice callbacks. A 30-second timeout caps an unresponsive one-shot session. A matching untrained wake phrase can schedule one command listen after the existing short delay; the old result token is consumed first, and Stop remains available during that interval. All stops cancel/destroy the recognizer defensively and remove its scheduled callbacks.

## Verification

From repository root:

```sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -d "$out" src/com/phonei/app/SpeechSession.java tests/wake/SpeechSessionTest.java
java -cp "$out" com.phonei.app.SpeechSessionTest
```

Pure token checks cover duplicate and stale results, timeout/stop invalidation, pending handoff cancellation, new sessions, explicit retry and all capture eligibility conditions. Android source compilation verifies API usage; it does not prove real recognition callbacks.

Extend the opt-in [installed UX QA](INSTALLED-UX-QA.md) with a separate one-shot profile on a local-recognizer-capable image: Deny and Only this time Android prompts, no automatic listening after grant, fresh tap, Stop, Back/Home, screen off/lock/reopen, and draft preserved on cancellation. Inject controlled results only in a future test-only callback harness; verify stale successes/errors and duplicate wake results cannot change the composer. Real microphones, noisy rooms, hardware service availability, lock timing, recognized text accuracy and power usage still require physical-device validation. Do not claim screen-off or background wake, speaker authentication or cloud recognition.

References: [SpeechRecognizer lifecycle](https://developer.android.com/reference/android/speech/SpeechRecognizer), [runtime permissions](https://developer.android.com/training/permissions/requesting#one-time), [screen-off intent](https://developer.android.com/reference/android/content/Intent#ACTION_SCREEN_OFF), [context receiver scope](https://developer.android.com/develop/background-work/background-tasks/broadcasts).
