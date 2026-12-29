# Installed speech-language capability policy

This is a new pure model and test fixture, not a live Android service integration. It performs no recognition, network access or model download. Offline speech is separate from Phonei's text-language catalog and cloud UI packs.

## User-facing states

| State | Meaning / next action |
|---|---|
| Service unavailable (API below 31, or no installed on-device recognizer) | “Local speech is unavailable. Type your command.” |
| Support unknown (API 31–32, declined/failed API 33+ support query) | “Local speech is available, but this language has not been verified. Try it on-device or type.” Only a fresh tap may attempt recognition. |
| Installed for this recognition request and exact BCP 47 tag | “Ready for local speech.” Still requires explicit capture with microphone permission and foreground guard. |
| Download pending | “Language model download is pending. Wait or type.” Do not request another download automatically. |
| Downloadable | “This language needs a speech model. Download only if you choose, or type.” A separate explicit download action may be offered; this module never performs it. |
| Online only, tag invalid, or not reported for this request | “This language is not verified for local speech. Type or choose an installed language.” Never select an online recognizer. |

The model compares canonical BCP 47 tags without assuming that a base language, different region, script, or dialect is interchangeable. A missing language in a successful result is labeled not reported, rather than asserting it is never supported. Install/pending/downloadable reports take precedence over online-only results. User-facing messages above are proposed localized labels, not changes to the current app catalog.

## Next integration hooks

1. Keep existing `MainActivity.hasOnDeviceSpeech()` as the API 31+ service gate. Before starting an explicitly requested capture, preserve the current `SpeechSession` consent/lifecycle checks. Do not use network recognition as a fallback.
2. On API 33+, use a separate short-lived local `SpeechRecognizer.createOnDeviceSpeechRecognizer` on the main thread for capability probing. Query `checkRecognitionSupport` with the same intended recognition intent and selected `LanguageEngine.speechTag`. Process `RecognitionSupportCallback` on the main executor, generation-check current page/language/query, and always destroy the temporary recognizer when done/cancelled/timed out. Pass installed/pending/supported/online lists to `reported`. On errors (including `ERROR_CANNOT_CHECK_SUPPORT`), use `unknown`. API 31–32 can report only local service availability. A successful support query never grants microphone access or auto-arms capture. Prefer querying after the user opens voice settings; do not request audio or model download merely to populate status.
3. The user's separate model-download button may invoke `triggerModelDownload` only after review of the exact language and possible network usage. API 33 supports the basic call; API 34+ provides a model-download listener when offered by the service. Requery after completion; do not infer installation from the request, progress, or merely a pending callback. Retain typing and other installed choices. This code intentionally contains no download call.
4. For explicitly selected Auto mode on API 34+, `autoSwitch` returns a request-only plan only when at least two desired exact tags are already installed for this request. Use only its installed allowlist with `EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES` and the selected switch preference. Otherwise remain in a single requested language without silently downloading anything. The recognizer may ignore switching extras; even if a per-chunk `LANGUAGE_SWITCH_RESULT_SUCCEEDED` is received, record only that chunk. No callback means not reported, not successful. `SKIPPED_NO_MODEL` can also mean the language was not allowlisted.

## Verification

```sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -d "$out" src/com/phonei/app/OfflineSpeechCapabilities.java tests/wake/OfflineSpeechCapabilitiesTest.java
java -cp "$out" com.phonei.app.OfflineSpeechCapabilitiesTest
```

Fixtures cover older SDKs, service absence, failed/malformed query, installed/pending/downloadable precedence, region/script distinction, online-only exclusion, unknown support, immutable Auto allowlists, and observed per-chunk switching results. Device-specific language availability, pack size, network behavior, offline accuracy, and actual switch support need real-device or emulator validation after integration.

Official Android references: [RecognitionSupport](https://developer.android.com/reference/android/speech/RecognitionSupport), [SpeechRecognizer support and download](https://developer.android.com/reference/android/speech/SpeechRecognizer), [RecognizerIntent switching extras](https://developer.android.com/reference/android/speech/RecognizerIntent#EXTRA_ENABLE_LANGUAGE_SWITCH), and [RecognitionListener language detection](https://developer.android.com/reference/android/speech/RecognitionListener#onLanguageDetection(android.os.Bundle)).
