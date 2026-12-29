#!/usr/bin/env bash
# Installed-app evidence; invoke only after emulator-smoke.sh has installed both APKs.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${ANDROID_SERIAL:-}" in emulator-*) ;; *) echo "Dedicated emulator required" >&2; exit 1;; esac
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 &&
      "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]]; then
    echo "Refusing QA on a non-emulator" >&2; exit 1
fi
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
case "$sdk" in 30|36) ;; *) echo "QA target API 30 or 36 required" >&2; exit 1;; esac
old_font=$(adb shell settings get system font_scale | tr -d '\r')
old_night=$(adb shell cmd uimode night | tr -d '\r' | awk '{print $NF}')
old_ime=$(adb shell settings get secure show_ime_with_hard_keyboard | tr -d '\r')
scratch=$(mktemp -d)
restore_qa() {
    adb shell wm size reset || true
    adb shell wm density reset || true
    if [[ -z "$old_font" || "$old_font" = null ]]; then adb shell settings delete system font_scale || true
    else adb shell settings put system font_scale "$old_font" || true; fi
    case "$old_night" in yes|no|auto) adb shell cmd uimode night "$old_night" || true;; esac
    if [[ "${PHONEI_KEYBOARD_QA:-false}" = true ]]; then
        if [[ -z "$old_ime" || "$old_ime" = null ]]; then adb shell settings delete secure show_ime_with_hard_keyboard || true
        else adb shell settings put secure show_ime_with_hard_keyboard "$old_ime" || true; fi
    fi
    rm -rf "$scratch"
}
trap restore_qa EXIT
# This runner enables hardware keyboard input. Expose Android's real software
# IME on the disposable emulator only, then restore the previous test setting.
if [[ "${PHONEI_KEYBOARD_QA:-false}" = true ]]; then
    adb shell settings put secure show_ime_with_hard_keyboard 1
    test "$(adb shell settings get secure show_ime_with_hard_keyboard | tr -d '\r')" = 1
fi
mkdir -p qa-artifacts
adb shell mkdir -p /data/local/tmp/phonei-qa
run_profile() {
    local profile=$1 size=$2 density=$3 font=$4 night=$5 keyboard=${6:-false} log="$scratch/$1.log"
    adb shell wm size "$size"
    adb shell wm density "$density"
    adb shell settings put system font_scale "$font"
    adb shell cmd uimode night "$night"
    adb shell pm clear com.phonei.app.dev
    local status=0
    adb shell am instrument -w -r -e profile "$profile" -e keyboard_check "$keyboard" \
        com.phonei.emulator.tests/com.phonei.emulator.PhoneiUxSmoke | tee "$log" || status=$?
    if [ "$status" -ne 0 ] || grep -Fq 'shortMsg=Process crashed' "$log"; then
        bash scripts/print-emulator-crash.sh || true
    fi
    if [[ "$profile" = background-wake ]]; then
        # Fixed app-emitted lifecycle/reason booleans only; never dump general logcat/audio.
        adb logcat -d -v brief -s PhoneiWake:I '*:S' | grep -E 'PhoneiWake.*: (state=(IDLE|STARTING|LISTENING|STOPPING) reason=[A-Z_]+|preflight rejected=[A-Z_]+|preflight visible=(true|false) unlocked=(true|false) mic=(true|false) notifications=(true|false) trained=(true|false)|service start rejected: stale token)$' | tail -30 || true
    fi
    # Collect only fixed checkpoint files and validated JSON, including partial evidence on failure.
    python3 scripts/collect-ux-evidence.py "$profile" "$sdk" "$log" qa-artifacts "$keyboard"
    test "$status" -eq 0
    grep -Fq "PHONEI_QA_PASS profile=$profile " "$log"
    grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$log"
}
if [[ "${PHONEI_LOCALE_ONLY:-false}" = true ]]; then
    [[ "$sdk" = 36 && "${PHONEI_LOCALE_QA:-false}" = true ]]
    run_profile compact-short-hindi-dark-large-font 640x1136 320 2.0 yes
    run_profile compact-short-rtl-dark-large-font 640x1136 320 2.0 yes
    run_profile compact-short-rtl-fallback-dark-large-font 640x1136 320 2.0 yes
    exit 0
fi
if [[ "$sdk" = 30 ]]; then
    run_profile compact-light 720x1440 320 1.0 no
    run_profile voice-once 720x1440 320 1.0 no
else
    run_profile compact-dark-large-font 720x1440 320 2.0 yes
    run_profile voice-deny 720x1440 320 1.0 no
    run_profile voice-once 720x1440 320 1.0 no
    run_profile assistant-entry 720x1440 320 1.0 no
    run_profile background-wake 720x1440 320 1.0 no
    if [[ "${PHONEI_RESPONSIVE_UX:-false}" = true ]]; then
        run_profile compact-short-dark-large-font 640x1136 320 2.0 yes "${PHONEI_KEYBOARD_QA:-false}"
        run_profile compact-light-large-font 720x1440 320 2.0 no
        run_profile phone-landscape-dark-large-font 1136x640 320 2.0 yes "${PHONEI_KEYBOARD_QA:-false}"
    fi
    if [[ "${PHONEI_LOCALE_QA:-false}" = true ]]; then
        run_profile compact-short-hindi-dark-large-font 640x1136 320 2.0 yes
        run_profile compact-short-rtl-dark-large-font 640x1136 320 2.0 yes
        run_profile compact-short-rtl-fallback-dark-large-font 640x1136 320 2.0 yes
    fi
    if [[ "${PHONEI_FULL_UX:-false}" = true || "${PHONEI_RESPONSIVE_UX:-false}" = true ]]; then
        run_profile expanded-light 1600x1200 240 1.0 no
        run_profile expanded-dark-large-font 1600x1200 240 2.0 yes
    fi
fi
if [[ "${PHONEI_CAPABILITY_QA:-false}" = true ]]; then
    run_profile voice-capability 720x1440 320 1.0 no
fi
