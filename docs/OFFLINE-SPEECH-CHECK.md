# Check offline speech language — explicit settings integration

Open **Settings → Voice & wake word → Check offline speech language**. The dialog shows the chosen or Auto-resolved speech locale and checks only that single, exact language request. A result may be installed, pending download, downloadable but not installed, online only (not used), not reported, unavailable, or unknown. Android 31–32 can report whether an on-device service exists but cannot verify a specific model. No microphone permission, recording, transcript, app cloud API, or model download is requested by this dialog. It does not alter saved voice language, start listening or automatically switch languages.

On Android 33+, a short-lived **on-device** SpeechRecognizer calls `checkRecognitionSupport`, without starting speech. A ten-second timeout, error or absent result displays unknown instead of implying unsupported or installed. The callback token can be consumed once. Dismissing the dialog, leaving the settings page, refreshing/changing the selected language, pausing, receiving screen-off, or destroying the activity cancels the query and destroys the temporary recognizer. A result may update only the current resumed, unlocked and interactive settings view, the same dialog, and the same selected tag. The separate existing one-shot recognizer is not used by the probe.

No download action is present in this slice. Downloadable and pending are informational states, not invitations to an unreviewed network request. A user can select another voice language or type. Locale capability does not certify accuracy, OEM behavior, microphone support or Auto language switching; see [OFFLINE-SPEECH-CAPABILITIES.md](OFFLINE-SPEECH-CAPABILITIES.md).

## Verification

```sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -d "$out" src/com/phonei/app/{OfflineSpeechCapabilities,SpeechCapabilityQuery}.java \
  tests/wake/{OfflineSpeechCapabilitiesTest,SpeechCapabilityQueryTest}.java
java -cp "$out" com.phonei.app.OfflineSpeechCapabilitiesTest
java -cp "$out" com.phonei.app.SpeechCapabilityQueryTest
```

Token fixtures include duplicate callback, timeout, navigation cancellation, and replacement query; source assertions confirm the local-only check boundary and dialog/language/view guards. API36 source compilation validates Android API usage but is not proof of a live platform response.

Next installed-app QA: API30 no service → typing fallback message; API31/32 local service → per-language model unknown; API33+ with different actual packs, support callback unsupported/error, and dismissed or backgrounded dialog → no stale response. Confirm microphone permission stays unchanged and Phonei does not show capture or initiate a model download. Verify returned states against a real recognizer; never fabricate installed models.

Android references: [SpeechRecognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer#checkRecognitionSupport(android.content.Intent,java.util.concurrent.Executor,android.speech.RecognitionSupportCallback)), [RecognitionSupport](https://developer.android.com/reference/android/speech/RecognitionSupport), [system receiver lifecycle](https://developer.android.com/develop/background-work/background-tasks/broadcasts).
