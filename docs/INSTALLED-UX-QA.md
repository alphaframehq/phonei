# Installed-app responsive and voice QA (opt-in)

**Scope:** This test-only entry point uses the real Phonei development application on a freshly cleared emulator. It is not run by the four-scenario baseline smoke test. It is currently a source/test artifact, not evidence of a successful emulator execution. No distributable APK, audio, secret or customer data is produced.

## Runner integration

When the preceding batch is green, compile `tests/emulator/PhoneiUxSmoke.java` alongside `PhoneiSmoke.java` in the existing script. Its existing D8 class glob includes the new class. Add a second instrumentation entry to the existing test APK manifest, retaining the existing instrumentation:

```xml
<instrumentation android:name="com.phonei.emulator.PhoneiUxSmoke"
    android:targetPackage="com.phonei.app.dev"
    android:label="Phonei installed-app UX and voice QA"/>
```

Run the existing app/test packaging and baseline smoke first, then an opt-in QA phase **on the same dedicated emulator**, preserving the `cases=4` baseline assertion. Never use a physical or personal device; the class rejects non-emulator/non-dev targets and existing app preferences. Change display settings only on the dedicated emulator.

```sh
set -euo pipefail
case "${ANDROID_SERIAL:?Set emulator serial}" in emulator-*) ;; *) exit 1 ;; esac
old_font=$(adb shell settings get system font_scale | tr -d '\r')
old_night=$(adb shell cmd uimode night | tr -d '\r' | awk '{print $NF}')
restore_qa() {
  adb shell wm size reset
  adb shell wm density reset
  if [ -z "$old_font" ] || [ "$old_font" = null ]; then adb shell settings delete system font_scale
  else adb shell settings put system font_scale "$old_font"; fi
  case "$old_night" in yes|no|auto) adb shell cmd uimode night "$old_night";; esac
}
trap restore_qa EXIT
mkdir -p qa-artifacts
adb shell mkdir -p /data/local/tmp/phonei-qa
run_profile() {
  profile=$1 size=$2 density=$3 font=$4 night=$5
  adb shell wm size "$size"
  adb shell wm density "$density"
  adb shell settings put system font_scale "$font"
  adb shell cmd uimode night "$night"
  adb shell pm clear com.phonei.app.dev
  adb shell am instrument -w -r -e profile "$profile" \
    com.phonei.emulator.tests/com.phonei.emulator.PhoneiUxSmoke | tee "qa-artifacts/$profile.result.tmp"
  grep -Fq "PHONEI_QA_PASS profile=$profile " "qa-artifacts/$profile.result.tmp"
  grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "qa-artifacts/$profile.result.tmp"
}
run_profile compact-light            720x1440 320 1.0 no
run_profile compact-dark-large-font  720x1440 320 2.0 yes
run_profile expanded-light          1600x1200 240 1.0 no
run_profile expanded-dark-large-font 1600x1200 240 2.0 yes
run_profile voice-deny               720x1440 320 1.0 no
run_profile voice-once               720x1440 320 1.0 no
```

Start with this matrix on API 36 and compact-light + unavailable-service fallback on API 30. Profile assertions check actual target configuration rather than trusting the requested overrides. Use a fresh fixture for each run. If the device image is slow, keep the extra suite opt-in until CI timing is measured. Shell examples are for an empty GitHub Actions emulator, where display overrides are restored to the original device defaults.

The test uses direct fixed UiAutomation commands for screenshot capture and file size validation, not shell quoting; this is compatible with the Android Runtime.exec implementation. Pull only filenames explicitly reported as `PHONEI_QA_SCREEN` and validated against the fixed profile/checkpoint allowlist from the test, e.g.:

```sh
adb pull /data/local/tmp/phonei-qa/compact-light-home.png qa-artifacts/compact-light-home.png
adb pull /data/local/tmp/phonei-qa/compact-light-settings.png qa-artifacts/compact-light-settings.png
```

Extract the structured `PHONEI_QA_CONFIG` and `PHONEI_QA_TARGET` JSON lines, and the final `PHONEI_QA_PASS` voice disposition, into short profile metadata (do not upload raw result logs). Check that the PNGs are nonempty/decodable. A workflow upload step should be outside the emulator runner after it exits, with short retention and an allowlist of only QA PNGs and metadata JSON. Never upload `build/`, APKs, test APKs, signing keys, raw logs, preferences, audio, or screenshots from an unrelated package. Preserve partial artifacts for valid completed checkpoints on failure.

## Acceptance and boundaries

- UX navigation: verified expected page, visible actionable composer bounds, scroll-reachable device/settings/routine controls. Screens: Home, device and tools, research + URL dialog, automation, settings + privacy, and calculator approval. Only example labels and `https://example.org` hint are used; no data sent or fetched and no Android handoff is approved.
- Use actual screenshots for human review: verify no clipped or overlapping text, correct light/dark palette, usable scroll and composer, readable headings and primary controls. The source test reports the real Send target dimensions; visual and 48dp touch-target review is separate. Android 14+ may scale 200% fonts nonlinearly. Hardware-keyboard-enabled runner cannot certify soft-keyboard, TalkBack, split-screen, RTL, hinge or OEM layout; test these separately.
- Voice: emulator eligibility probes the actual on-device recognizer. A missing service must produce `NO_ON_DEVICE_SERVICE`, which certifies typing fallback only. Available devices use synthetic 3x241 acoustic vectors in test-only preferences, not human voice. The native permission controller's Deny / Only this time buttons are clicked and actual permission state checked. Grant must not start trained listening; the next explicit tap may start a foreground bounded attempt, then Stop and, if still granted and rearmed, Home/resume are checked. Outcomes explicitly distinguish `DENIAL_VERIFIED`, `ONE_TIME_VERIFIED_CAPTURE_NOT_OBSERVED`, `ONE_TIME_AND_STOP_VERIFIED`, and `ONE_TIME_STOP_BACKGROUND_VERIFIED`. Never equate a synthetic fixture, permission result or UI state with acoustic accuracy; physical lab checks are in [FOREGROUND-WAKE.md](FOREGROUND-WAKE.md).

Implementation references: [Android adb/screencap](https://developer.android.com/tools/adb), [UiAutomation](https://developer.android.com/reference/android/app/UiAutomation), [Android maximum font scale](https://developer.android.com/about/versions/14/features#non-linear-font-scaling), [runtime permissions](https://developer.android.com/training/permissions/requesting#one-time), and [GitHub workflow artifacts](https://docs.github.com/en/actions/tutorials/store-and-share-data).
