# Installed-app responsive and voice QA (opt-in)

**Scope:** This test-only entry point uses the real Phonei development application on a freshly cleared emulator, in separate CI jobs that do not alter the baseline smoke test. A source compile alone is not evidence of successful emulator execution. No distributable APK, audio, secret or customer data is produced.

## Runner integration

The separate `android-ux` job packages and installs both test entry points. To implement or audit it, compile `tests/emulator/PhoneiUxSmoke.java` alongside `PhoneiSmoke.java` in the existing script. Its existing D8 class glob includes the new class. Add a second instrumentation entry to the existing test APK manifest, retaining the existing instrumentation:

```xml
<instrumentation android:name="com.phonei.emulator.PhoneiUxSmoke"
    android:targetPackage="com.phonei.app.dev"
    android:label="Phonei installed-app UX and voice QA"/>
```

The existing baseline remains independently mandatory. Run the UX suite on its own dedicated emulator via `ANDROID_SERIAL=emulator-5554 bash scripts/emulator-smoke.sh --ux-only`. API 30 runs compact-light and voice fallback; API 36 runs compact-dark-large-font plus the two voice profiles. Manual workflow_dispatch with full_ux=true adds expanded profiles on API 36. The baseline `cases=4` assertion remains unchanged. Never use a physical or personal device; the class rejects non-emulator/non-dev targets and existing app preferences. Change display settings only on the dedicated emulator.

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

Use the script's fixed representative subset on routine CI; expanded profiles run with full_ux. Profile assertions check actual target configuration rather than trusting the requested overrides. Use a fresh fixture for each run. If the device image is slow, keep the extra suite opt-in until CI timing is measured. Shell examples are for an empty GitHub Actions emulator, where display overrides are restored to the original device defaults.

The test uses direct fixed UiAutomation commands for screenshot capture and file size validation, not shell quoting; this is compatible with the Android Runtime.exec implementation. Pull only filenames explicitly reported as `PHONEI_QA_SCREEN` and validated against the fixed profile/checkpoint allowlist from the test, e.g.:

```sh
adb pull /data/local/tmp/phonei-qa/compact-light-home.png qa-artifacts/compact-light-home.png
adb pull /data/local/tmp/phonei-qa/compact-light-settings.png qa-artifacts/compact-light-settings.png
```

Extract the structured `PHONEI_QA_CONFIG` and `PHONEI_QA_TARGET` JSON lines, and the final `PHONEI_QA_PASS` voice disposition, into short profile metadata (do not upload raw result logs). Check that the PNGs are nonempty/decodable. The workflow upload step runs outside the emulator runner after exit with seven-day retention and an allowlist of only QA PNGs and metadata JSON. Never upload `build/`, APKs, test APKs, signing keys, raw logs, preferences, audio, or screenshots from an unrelated package. Preserve partial artifacts for valid completed checkpoints on failure.

## Acceptance and boundaries

- UX navigation: verified expected page, visible actionable composer bounds, scroll-reachable device/settings/routine controls. Screens: Home, device and tools, research + URL dialog, automation, settings + privacy, and calculator approval. Only example labels and `https://example.org` hint are used; no data sent or fetched and no Android handoff is approved.
- Use actual screenshots for human review: verify no clipped or overlapping text, correct light/dark palette, usable scroll and composer, readable headings and primary controls. The source test reports the real Send target dimensions; visual and 48dp touch-target review is separate. Android 14+ may scale 200% fonts nonlinearly. Hardware-keyboard-enabled runner cannot certify soft-keyboard, TalkBack, split-screen, RTL, hinge or OEM layout; test these separately.
- Voice: emulator eligibility probes the actual on-device recognizer. A missing service must produce `NO_ON_DEVICE_SERVICE`, which certifies typing fallback only. Available devices use synthetic 3x241 acoustic vectors in test-only preferences, not human voice. The native permission controller's Deny / Only this time buttons are clicked and actual permission state checked. Grant must not start trained listening; the next explicit tap may start a foreground bounded attempt, then Stop and, if still granted and rearmed, Home/resume are checked. Outcomes explicitly distinguish `DENIAL_VERIFIED`, `ONE_TIME_VERIFIED_CAPTURE_NOT_OBSERVED`, `ONE_TIME_AND_STOP_VERIFIED`, and `ONE_TIME_STOP_BACKGROUND_VERIFIED`. Never equate a synthetic fixture, permission result or UI state with acoustic accuracy; physical lab checks are in [FOREGROUND-WAKE.md](FOREGROUND-WAKE.md).

Implementation references: [Android adb/screencap](https://developer.android.com/tools/adb), [UiAutomation](https://developer.android.com/reference/android/app/UiAutomation), [Android maximum font scale](https://developer.android.com/about/versions/14/features#non-linear-font-scaling), [runtime permissions](https://developer.android.com/training/permissions/requesting#one-time), and [GitHub workflow artifacts](https://docs.github.com/en/actions/tutorials/store-and-share-data).

## Second-batch evidence & visual follow-ups

[CI 52528620501](https://github.com/alphaframehq/phonei/actions/runs/52528620501) passed all seven jobs. The API 30 profile verified 360dp compact light, scale 1.0, Send target 298×48dp; the voice profile verified typing fallback with no local recognizer. API 36 verified 360dp, scale 2.0, dark, Send 298×52dp; native denial and one-time permission without auto-arming, explicit trained foreground capture and Stop passed. Background no-rearm and acoustic accuracy were not established. The actual [API 30 PNG archive](https://github.com/alphaframehq/phonei/actions/runs/52528620501/artifacts/18148012606) (10 images) and [API 36 PNG archive](https://github.com/alphaframehq/phonei/actions/runs/52528620501/artifacts/18147628546) (17 images) decoded successfully; retention is limited.

Visual inspection showed generally readable layouts and wrapping, but not full visual acceptance. Fix these observed issues before the next UI sign-off:

- API 36 initial Home in dark theme: system status/navigation icons appear dark against the dark surface; revisit system-bar appearance.
- API 36 dark public HTTPS dialog: URL hint and underline have insufficient contrast.
- API 36 200% fonts: the research prompt placeholder truncates within its single-line field. Prefer a short accessible hint or a responsive alternative.
- Native denial permission screenshot caught the dimmed app before the dialog finished painting. The instrumentation did click the native controller and verified denial; improve screenshot synchronization rather than treating the image itself as proof of the dialog.

## Third-batch accessibility regression and corrective QA

[Third CI 52530754641](https://github.com/alphaframehq/phonei/actions/runs/52530754641) originally passed six jobs and failed the compact dark 200%-font UX case at the Home **Control my phone** click. The captured Home viewport showed the hero and fixed composer with quick-action cards below the fold. The updated test requires the complete actionable target within the scroll viewport, asks Android to show it on screen, and uses bounded fresh scroll and actual input actions before checking the destination. It preserves all nine prior responsive checkpoints plus a mandatory pre-click `home-device-target` PNG. The scroll-thumb contrast/visibility fix addresses discoverability; responsive acceptance requires actual rerun images and not just a compile. See [recovery test details](HOME-NAVIGATION-QA-RECOVERY.md), [scroll discovery](SCROLL-DISCOVERY-QA.md).

## Fourth startup regression and repair

[The original fourth CI](https://github.com/alphaframehq/phonei/actions/runs/52532813746) packaged and installed successfully, but all five installed-app jobs exited with process crash before their first scenario. Source/backend passed. On review, the new appearance helper accessed the API30+ controller before the initial decor was installed: Android's [PhoneWindow implementation](https://android.googlesource.com/platform/frameworks/base/+/master/core/java/com/android/internal/policy/PhoneWindow.java) obtains the controller through its decor. Install the decor first, then retain the existing attach/focus reapplication and fallback. The source regression checks this order; actual restored startup and screenshot quality still require CI. The original run did not expose a crash stack. Future failing synthetic emulator instrumentation prints only a bounded Phonei app/test Java exception from the crash buffer, not full device logs or an artifact; all pass criteria remain unchanged.

## Verified startup repair and visual comparison

[Repair CI 52533965019](https://github.com/alphaframehq/phonei/actions/runs/52533965019) passed all eight jobs. Both mandatory API30/36 installed suites ran four scenarios, both compact UX profiles produced all ten required captures, and the API36 controlled-reader test passed two cases: cancelled read approval and valid real public preview with local-only analysis draft. No cloud provider call or private-network probe was made. The [API30 archive](https://github.com/alphaframehq/phonei/actions/runs/52533965019/artifacts/18150191728) (11 PNGs) and [API36 archive](https://github.com/alphaframehq/phonei/actions/runs/52533965019/artifacts/18150785715) (18 PNGs) all decoded successfully. Prior failed Home case and original startup failure remain recorded.

Actual 360dp dark/200% screenshots show a high-contrast scroll thumb, the whole `Control my phone` pre-click card, readable Calculator card, wrapping research prompt, and legible URL dialog example/outline. The native denial dialog was captured fully this time. The initial Home gesture indicator is **still nearly black** against dark background; subsequent screens show the white gesture indicator and status icons. Keep first-frame system-bar contrast open, rather than claiming complete visual acceptance. Voice capture/Stop is UI/permission-path verification, not keyword accuracy or proof of instantaneous hardware-release time.

[Expanded landscape QA](EXPANDED-LANDSCAPE-QA.md) now has two required extra captures for the expanded profiles when explicitly enabled via full_ux. [Offline speech capability QA](VOICE-CAPABILITY-INSTALLED-QA.md) is opt-in via speech_capability; it records only bounded capability status, own-process observations and synthetic screenshots, not audio. The default CI matrix remains the same representative compact/voice jobs.
