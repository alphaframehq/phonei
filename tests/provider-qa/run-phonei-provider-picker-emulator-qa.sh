#!/usr/bin/env bash
# Dedicated overlay test APK only, not normal dev or release.
set -euo pipefail
[[ "${PHONEI_PROVIDER_PICKER_QA:-false}" = true ]] || { echo "Explicit provider picker QA opt-in required" >&2; exit 1; }
case "${ANDROID_SERIAL:-}" in emulator-*) ;; *) echo "Dedicated emulator required" >&2; exit 1;; esac
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 &&
      "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]]; then exit 1; fi
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 36 ]] || exit 1
repo="${1:?Public integrated backend checkout}"; fixture="${2:?Reviewed provider-loopback-fixture.py}"
[[ -f "$repo/backend/admin/test_admin_transport.py" && -f "$fixture" ]] || exit 1
APP=com.phonei.app.dev
TEST=com.phonei.emulator.tests/com.phonei.emulator.DevProviderPickerSmoke
DIR=/data/local/tmp/phonei-provider-qa
adb shell dumpsys package "$APP" | grep -E '(^|[[:space:]])(pkgFlags|flags)=.*DEBUGGABLE' >/dev/null
adb shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$TEST (target=$APP)" >/dev/null
if adb shell test -e "$DIR"; then echo "Refusing prior QA directory" >&2;exit 1;fi
tmp=$(mktemp -d); chmod 700 "$tmp"
port=;pid=;own_port=0;own_dir=0
cleanup_profile(){
    if [[ "$own_port" = 1 ]]; then adb reverse --remove "tcp:$port" >/dev/null 2>&1 || true;own_port=0;fi
    if [[ "$own_dir" = 1 ]]; then adb shell rm -rf "$DIR" >/dev/null 2>&1 || true;adb shell pm clear "$APP" >/dev/null 2>&1 || true;own_dir=0;fi
    if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true;wait "$pid" 2>/dev/null || true;pid=;fi
}
cleanup(){ cleanup_profile; rm -rf "$tmp"; }
trap cleanup EXIT
for profile in openrouter gemini custom; do
    state="$tmp/$profile"
    PYTHONPATH="$repo/backend" python3 -B - "$fixture" "$state" <<'PY' >"$tmp/$profile-host.log" 2>&1 &
import runpy,sys
from pathlib import Path
from threading import Event
root=Path(sys.argv[2])
with runpy.run_path(sys.argv[1])["fixture"](root) as (port,ca):
    (root/"port").write_text(str(port))
    Event().wait()
PY
    pid=$!
    for _ in $(seq 1 100);do
        [[ -s "$state/port" ]] && break
        kill -0 "$pid" 2>/dev/null || { echo "Synthetic fixture startup failed" >&2;exit 1; }
        sleep .1
    done
    port=$(cat "$state/port")
    [[ "$port" =~ ^[0-9]+$ ]] && ((port>0&&port<=65535))
    adb reverse --no-rebind "tcp:$port" "tcp:$port" >/dev/null;own_port=1
    adb shell mkdir "$DIR";own_dir=1
    adb shell chmod 700 "$DIR"
    adb push "$state/phonei-provider-fixture-ca.pem" "$DIR/ca.pem" >/dev/null
    adb shell chmod 600 "$DIR/ca.pem"
    adb shell pm clear "$APP" >/dev/null
    status=0
    adb shell am instrument -w -r -e provider "$profile" -e fixture_port "$port" "$TEST" >"$tmp/$profile.log" || status=$?
    # Strict synthetic markers only; no raw credential/review text or log dumps.
    lists=2;[[ "$profile" != custom ]] || lists=1
    pass_marker="PHONEI_PROVIDER_PICKER_PASS provider=$profile actualReviews=true explicitModel=true noAutoSelect=true noAccidentalSend=true fixtureLists=$lists fixtureTests=5 editInvalidatesInFlight=true staleCatalogCleared=true realTls=true"
    failure_pattern='^PHONEI_PROVIDER_PICKER_FAIL stage=(startup|provider setup|fetch actual review cancellation|first page actual review and result|explicit next page review|actual fetched model selection|test reviewed cancel then success|test reviewed (401|429|timeout) (review|response|count)|active model edit cancels stale test|provider change invalidates model) type=[A-Za-z][A-Za-z0-9_$]{0,80}$'
    tr -d '\r' <"$tmp/$profile.log" | sed 's/^INSTRUMENTATION_RESULT: stream=//' >"$tmp/$profile-normalized.log"
    normalized="$tmp/$profile-normalized.log"
    pass_count=$(grep -Fxc "$pass_marker" "$normalized" || true)
    fail_count=$(grep -Ec "$failure_pattern" "$normalized" || true)
    code_count=$(grep -Ec '^INSTRUMENTATION_CODE: -?[0-9]+[[:space:]]*$' "$normalized" || true)
    if [[ "$pass_count" = 1 ]]; then printf '%s\n' "$pass_marker"; fi
    state_pattern='^PHONEI_PROVIDER_PICKER_STATE provider=(openrouter|gemini|custom) calls=[0-9]{1,3} lists=[0-9]{1,3} generations=[0-9]{1,3} rejected=[0-9]{1,3} timeoutMode=[0-9]{1,3} cancelMode=[0-9]{1,3}$'
    grep -E "$failure_pattern|$state_pattern|^INSTRUMENTATION_CODE: -?[0-9]+[[:space:]]*$" "$normalized" || true
    if [[ "$pass_count" = 0 && "$fail_count" = 0 ]]; then echo 'PHONEI_PROVIDER_PICKER_NO_RECOGNIZED_MARKER'; fi
    test "$status" -eq 0
    test "$pass_count" -eq 1
    test "$fail_count" -eq 0
    test "$code_count" -eq 1
    grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$normalized"
    cleanup_profile
done
