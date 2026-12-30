#!/usr/bin/env bash
# Real native core lifecycle QA, after APK install. Mutates only the disposable emulator's dev app.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ "${1:-}" != --disposable-emulator || ! "${ANDROID_SERIAL:-}" =~ ^emulator-[0-9]+$ ]]; then
    echo "Explicit --disposable-emulator with ANDROID_SERIAL=emulator-N required" >&2; exit 1
fi
adb=(adb -s "$ANDROID_SERIAL")
[[ "$("${adb[@]}" get-state)" == device ]]
if [[ "$("${adb[@]}" shell getprop ro.kernel.qemu | tr -d '\r')" != 1 &&
      "$("${adb[@]}" shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]]; then
    echo "Refusing non-emulator QA" >&2; exit 1
fi
[[ "$("${adb[@]}" shell getprop ro.build.version.sdk | tr -d '\r')" = 36 ]]
app=com.phonei.app.dev
test_entry=com.phonei.emulator.tests/com.phonei.emulator.PhoneiCoreLifecycleSmoke
"${adb[@]}" shell dumpsys package "$app" | grep -E '(^|[[:space:]])(pkgFlags|flags)=.*DEBUGGABLE' >/dev/null
"${adb[@]}" shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$test_entry (target=$app)" >/dev/null

out=$(mktemp -d)
cleanup(){
    local previous=$?
    trap - EXIT
    if ! "${adb[@]}" shell pm clear "$app" | tr -d '\r' | grep -Fxq 'Success'; then
        echo "Core lifecycle emulator cleanup failed" >&2
        [[ "$previous" -ne 0 ]] || previous=1
    fi
    rm -rf "$out"
    exit "$previous"
}
trap cleanup EXIT

clear_dev() {
    "${adb[@]}" shell pm clear "$app" | tr -d '\r' | grep -Fx 'Success' >/dev/null
}
run_phase() {
    local phase=$1 status=0 pass_count result_count
    "${adb[@]}" shell am instrument -w -r -e disposable yes -e phase "$phase" "$test_entry"         >"$out/$phase.log" || status=$?
    tr -d '\r' <"$out/$phase.log" | sed 's/^INSTRUMENTATION_RESULT: stream=//' >"$out/$phase.normalized"
    grep -E '^(PHONEI_CORE_LIFECYCLE_FAIL stage=[a-z-]+ type=[A-Za-z][A-Za-z0-9_$]{0,80}|INSTRUMENTATION_CODE: -?[0-9]+[[:space:]]*)$' "$out/$phase.normalized" >&2 || true
    grep -E '^PHONEI_CORE_LIFECYCLE_BACKGROUND profile=(landscape|portrait) births=[0-9]+ deaths=[0-9]+ config=[0-9]+ geometry=[0-9]+ saved=[0-9]+ ordinaryStops=[0-9]+ ordinaryPauses=[0-9]+ privateDrops=[0-9]+ launcherPortrait=(true|false) samePid=(true|false) sameTask=(true|false)$' "$out/$phase.normalized" >&2 || true
    pass_count=$(grep -Ec "^PHONEI_CORE_LIFECYCLE_PASS phase=$phase pid=[0-9]+$" "$out/$phase.normalized" || true)
    result_count=$(grep -Ec '^INSTRUMENTATION_CODE: -?[0-9]+[[:space:]]*$' "$out/$phase.normalized" || true)
    if [[ "$status" -ne 0 || "$pass_count" -ne 1 || "$result_count" -ne 1 ]] ||
        grep -Eq 'PHONEI_CORE_LIFECYCLE_FAIL|shortMsg=Process crashed' "$out/$phase.normalized" ||
        ! grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$out/$phase.normalized"; then
        echo "Native core lifecycle evidence did not pass: $phase" >&2
        return 1
    fi
    grep -E "^PHONEI_CORE_LIFECYCLE_PASS phase=$phase pid=[0-9]+$" "$out/$phase.normalized" >&2
    sed -nE "s/^PHONEI_CORE_LIFECYCLE_PASS phase=$phase pid=([0-9]+)$/\1/p" "$out/$phase.normalized"
}

clear_dev
before=$(run_phase foreground)
# Force-stop precisely between native instrumentations. The separate live-task test
# below establishes a non-force-stopped background process death and unknown action outcome.
"${adb[@]}" shell am force-stop "$app"
pid=x
for _ in {1..25}; do
    pid=$("${adb[@]}" shell pidof "$app" 2>/dev/null | tr -d '\r' || true)
    [[ -z "$pid" ]] && break
    sleep .2
done
[[ -z "$pid" ]]
after=$(run_phase cold)
[[ "$before" =~ ^[0-9]+$ && "$after" =~ ^[0-9]+$ && "$before" != "$after" ]]
# Independently uses real Settings handoff only after deliberate Allow once,
# with am kill (no force-stop fallback), native UI and distinct Linux PIDs.
PHONEI_RECOVERY_TEST_RESET=1 python3 -B tests/emulator/recovery_process_death.py
echo 'PHONEI_CORE_LIFECYCLE_ALL_PASS restoredDraftAndCaret=true restoredNavigation=true separateColdProcess=true noReplay=true'
