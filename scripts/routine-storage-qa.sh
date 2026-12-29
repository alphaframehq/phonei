#!/usr/bin/env bash
# Opt-in only: installed DEV package + signed test package on a dedicated fresh emulator.
set -euo pipefail
if [[ "${1:-}" != --disposable-emulator ]]; then
  echo "Usage: ANDROID_SERIAL=emulator-5554 bash routine-storage-qa.sh --disposable-emulator" >&2
  exit 1
fi
case "${ANDROID_SERIAL:-}" in emulator-*) ;; *) echo "Dedicated emulator required" >&2; exit 1;; esac
adb=(adb -s "$ANDROID_SERIAL")
[[ "$("${adb[@]}" get-state)" == device ]]
if [[ "$("${adb[@]}" shell getprop ro.kernel.qemu | tr -d '\r')" != 1 && "$("${adb[@]}" shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]]; then
  echo "Refusing non-emulator" >&2; exit 1
fi
sdk=$("${adb[@]}" shell getprop ro.build.version.sdk | tr -d '\r')
case "$sdk" in 30|36) ;; *) echo "Expected API30 or API36 emulator" >&2; exit 1;; esac
app=com.phonei.app.dev
entry=com.phonei.emulator.tests/com.phonei.emulator.RoutineStorageSmoke
"${adb[@]}" shell pm path "$app" | grep -q '^package:'
"${adb[@]}" shell pm list instrumentation | grep -Fq "$entry"
cleanup(){
  local prior=$?
  trap - EXIT
  # Only after the explicit serial, qemu and signed test entry guards.
  if ! "${adb[@]}" shell pm clear "$app" | grep -q '^Success'; then
    echo "Synthetic test state cleanup failed" >&2
    [[ "$prior" -ne 0 ]] || prior=1
  fi
  exit "$prior"
}
trap cleanup EXIT
run_phase(){
  local profile=$1 phase=$2 log status=0
  # Force-stop outside installed instrumentation, then start a separate target process.
  "${adb[@]}" shell am force-stop "$app"
  # A stopped target must have no remaining process before the new instrumentation.
  local pid
  for attempt in {1..15}; do
    pid=$("${adb[@]}" shell pidof "$app" 2>/dev/null | tr -d '\r' || true)
    [[ -z "$pid" ]] && break
    sleep 0.2
  done
  [[ -z "$pid" ]]
  log=$("${adb[@]}" shell am instrument -w -r -e disposable yes -e profile "$profile" -e phase "$phase" "$entry") || status=$?
  printf '%s\n' "$log"
  [[ "$status" -eq 0 ]]
  grep -Fq "PHONEI_ROUTINE_STORAGE_PASS profile=$profile phase=$phase " <<< "$log"
  grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' <<< "$log"
}
for profile in checkpoint-type routes-type routes-json meta-type meta-json ledger-type routine-restart reminder-restart; do
  "${adb[@]}" shell pm clear "$app" | grep -q '^Success'
  run_phase "$profile" seed
  if [[ "$profile" == reminder-restart ]]; then run_phase "$profile" claim; fi
  run_phase "$profile" verify
  if [[ "$profile" == checkpoint-type || "$profile" == routine-restart || "$profile" == reminder-restart ]]; then run_phase "$profile" cancelled; fi
done
# EXIT trap removes synthetic dev state and preserves the original failure status.
echo "PHONEI_ROUTINE_STORAGE_ALL_PASS api=$sdk"
