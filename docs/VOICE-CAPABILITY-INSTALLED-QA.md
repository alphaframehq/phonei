# Optional installed offline speech-capability QA

The `voice-capability` profile tests the real Settings → Voice & wake word → Check offline speech language flow. It uses the existing dedicated development emulator/test APK, fresh cleared app data and an explicit English voice-language preference (current request tag en-IN). It does **not** seed acoustic enrollment, model support, microphone permission, or recognition results. This is source/test preparation, not an actual model-check result.

## What the installed test verifies

- Probe availability using the platform's actual on-device recognizer service. API 30 or absent service must show the typing fallback. API 31–32 with a local service must state that individual models cannot be reported. API 33+ with a local service may report installed, pending, downloadable-but-not-installed, online-only-not-used, not reported or unknown/error/timeout, using the app's actual status text. The test never demands an installed model merely because the platform API exists.
- Open the explicit settings row and verify the actual dialog for English · en-IN. Before, during and after the query, check that microphone permission stays ungranted, no PermissionController, recording UI, Cloud AI consent or Download action appears, and the target app stays in view.
- On API 30+, query **only the target process UID/package** recording AppOp using the platform API. Any observed active recording fails the test. If unavailable or unsupported, metadata says `UNAVAILABLE`, not verified inactive. This records observed ongoing AppOps at poll points; it is not a trace of every transient Android operation.
- Compare app-UID transmitted/received bytes before and after the flow if both counters are available, otherwise record `UNAVAILABLE`. An observed change warrants investigation, not an attribution to any particular provider. This cannot monitor independent platform service network activity.
- Close the result, start a second explicit check and immediately dismiss with Back, then navigate back to Settings. Wait beyond the app's ten-second query timeout and assert no returned stale dialog, permission prompt, capture or cloud action. Report whether the second dialog really showed the pending checking state before dismissal; if a quick service response finished first, the test only proves dismissal/navigation, not a pending callback race.

Source token and capability-boundary checks remain separate in [OFFLINE-SPEECH-CHECK.md](OFFLINE-SPEECH-CHECK.md). AppOps and traffic evidence, no recording-permission grant and no download action must not be overstated as proof of what an OS/vendor recognizer might independently do. The actual app probe invokes the local capability API, not startListening, triggerModelDownload, network recognition or a cloud request.

## Optional invocation and artifact handling

On a **dedicated disposable** API30/36 emulator with the exact app and test APK already installed by the existing runner:

```sh
case "${ANDROID_SERIAL:?Set emulator serial}" in emulator-*) ;; *) exit 1 ;; esac
adb shell pm clear com.phonei.app.dev
adb shell am instrument -w -r -e profile voice-capability \
  com.phonei.emulator.tests/com.phonei.emulator.PhoneiUxSmoke
```

API31/32 fallback code is also testable after installing the same app/test on a disposable emulator of that API. The existing CI matrix is API30/36; do not claim actual API31/32 coverage until such an image is tested. Do not repeatedly build packages for this profile; reuse the runner's already installed candidate.

When making this opt-in suite runnable via the existing CI, separately extend its collector/profile allowlist:

- Profile: `voice-capability` only.
- Fixed screenshot slugs: `capability-settings`, `capability-result`, `capability-dismissed`; all three required on success.
- `PHONEI_QA_PASS` voice outcome: `CAPABILITY_NO_SERVICE`, `CAPABILITY_LEGACY_UNKNOWN`, `CAPABILITY_INSTALLED`, `CAPABILITY_DOWNLOAD_PENDING`, `CAPABILITY_DOWNLOADABLE`, `CAPABILITY_ONLINE_ONLY`, `CAPABILITY_NOT_REPORTED`, or `CAPABILITY_UNKNOWN`. Preserve existing profile outcomes and checkpoints.
- Optional `PHONEI_QA_CAPABILITY` structured metadata: exact profile/SDK/status, boolean `pendingObserved`, `microphoneOp` (`INACTIVE_OBSERVED` or `UNAVAILABLE`) and `uidTraffic` (`UNCHANGED` or `UNAVAILABLE`). Validate and retain only these fields, no raw logs, permissions history, app data, audio, APKs or provider payload.

References: [Android AppOps active-state query](https://developer.android.com/reference/android/app/AppOpsManager#isOpActive(java.lang.String,int,java.lang.String)), [TrafficStats](https://developer.android.com/reference/android/net/TrafficStats), [recognizer capability API](https://developer.android.com/reference/android/speech/SpeechRecognizer#checkRecognitionSupport(android.content.Intent,java.util.concurrent.Executor,android.speech.RecognitionSupportCallback)).
