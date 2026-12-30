#!/usr/bin/env bash
# Run only on a disposable SDK36 emulator after the test APK has been installed.
set -euo pipefail
if [[ "${PHONEI_INSTALLED_STREAM_QA:-false}" != true ]]; then
    echo "Explicit PHONEI_INSTALLED_STREAM_QA=true required" >&2; exit 1
fi
case "${ANDROID_SERIAL:-}" in emulator-*) ;; *) echo "Dedicated emulator required" >&2; exit 1;; esac
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 &&
      "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]]; then
    echo "Refusing non-emulator QA" >&2; exit 1
fi
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 36 ]] || { echo "SDK36 required" >&2; exit 1; }
APP=com.phonei.app.dev
TEST=com.phonei.emulator.tests/com.phonei.emulator.PhoneiStreamSmoke
DEVICE_DIR=/data/local/tmp/phonei-stream-qa
adb shell dumpsys package "$APP" | grep -E '(^|[[:space:]])(pkgFlags|flags)=.*DEBUGGABLE' >/dev/null
adb shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$TEST (target=$APP)" >/dev/null
if adb shell test -e "$DEVICE_DIR"; then
    echo "Refusing preexisting fixture directory" >&2; exit 1
fi
repo="${1:?Exact integrated repository checkout path required}"
fixture="${2:?Absolute reviewed qa_stream_gateway_fixture.py required}"
[[ -f "$repo/backend/server.py" && -f "$fixture" ]] || exit 1
tmp=$(mktemp -d)
chmod 700 "$tmp"
pid=;gw=;ctl=;own_gw=0;own_ctl=0;own_dir=0
cleanup() {
    if [[ "$own_gw" = 1 ]]; then adb reverse --remove "tcp:$gw" >/dev/null 2>&1 || true; fi
    if [[ "$own_ctl" = 1 ]]; then adb reverse --remove "tcp:$ctl" >/dev/null 2>&1 || true; fi
    if [[ "$own_dir" = 1 ]]; then adb shell rm -rf "$DEVICE_DIR" >/dev/null 2>&1 || true; adb shell pm clear "$APP" >/dev/null 2>&1 || true; fi
    if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; fi
    rm -rf "$tmp"
}
trap cleanup EXIT
PYTHONPATH="$repo/backend" python3 -B "$fixture" "$tmp/state" >"$tmp/fixture.log" 2>&1 &
pid=$!
for _ in $(seq 1 100); do
    if [[ -f "$tmp/state/fixture.json" ]] && grep -Fx 'PHONEI_QA_LOOPBACK_FIXTURE_READY' "$tmp/fixture.log" >/dev/null; then break; fi
    kill -0 "$pid" 2>/dev/null || { echo "Local fixture failed to start" >&2; exit 1; }
    sleep .1
done
grep -Fx 'PHONEI_QA_LOOPBACK_FIXTURE_READY' "$tmp/fixture.log" >/dev/null
# Print only port integers to shell, never the synthetic token/config.
read -r gw ctl < <(python3 - "$tmp/state/fixture.json" <<'PY'
import json,sys
d=json.load(open(sys.argv[1]));g,c=d["gatewayPort"],d["controlPort"]
assert isinstance(g,int) and isinstance(c,int) and 0<g<=65535 and 0<c<=65535 and g!=c
print(g,c)
PY
)
adb reverse --no-rebind "tcp:$gw" "tcp:$gw" >/dev/null;own_gw=1
adb reverse --no-rebind "tcp:$ctl" "tcp:$ctl" >/dev/null;own_ctl=1
adb shell mkdir "$DEVICE_DIR";own_dir=1
adb shell chmod 700 "$DEVICE_DIR"
# Only synthetic token config and public CA PEM; no CA/server keys or raw provider data.
adb push "$tmp/state/fixture.json" "$DEVICE_DIR/fixture.json" >/dev/null
adb push "$tmp/state/synthetic-installed-qa-ca.pem" "$DEVICE_DIR/ca.pem" >/dev/null
adb shell chmod 600 "$DEVICE_DIR/fixture.json" "$DEVICE_DIR/ca.pem"
adb shell pm clear "$APP" >/dev/null
status=0
adb shell am instrument -w -r "$TEST" >"$tmp/qa.log" || status=$?
# Android prints stream results inline or on the line after its result prefix.
# Permit only exact synthetic marker syntax, never raw logs/accessibility trees.
pass_marker='PHONEI_STREAM_UI_PASS realTls=true prefixBeforeRelease=true cancelledUpstream=true exactFinalCommit=true freshRequest=true homeCancelled=true calls=4 tts=NOT_TESTED'
failure_pattern='^PHONEI_STREAM_UI_FAIL stage=(startup|fixture ready|real gateway setup|gateway launcher|gateway open AI|gateway open credentials|gateway enter endpoint|gateway enter token|gateway save credential|gateway enable live toggle|gateway return chat|review not sent|actual first prefix before release|Stop and fresh stream|Home drops real pending stream) type=[A-Za-z][A-Za-z0-9_$]{0,80}$'
tr -d '\r' <"$tmp/qa.log" | sed 's/^INSTRUMENTATION_RESULT: stream=//' >"$tmp/normalized.log"
pass_count=$(grep -Fxc "$pass_marker" "$tmp/normalized.log" || true)
fail_count=$(grep -Ec "$failure_pattern" "$tmp/normalized.log" || true)
result_count=$(grep -Ec '^INSTRUMENTATION_CODE: -?[0-9]+[[:space:]]*$' "$tmp/normalized.log" || true)
if [[ "$pass_count" = 1 ]]; then printf '%s\n' "$pass_marker"; fi
grep -E "$failure_pattern" "$tmp/normalized.log" || true
grep -E '^INSTRUMENTATION_CODE: -?[0-9]+[[:space:]]*$' "$tmp/normalized.log" || true
if [[ "$pass_count" = 0 && "$fail_count" = 0 ]]; then
    echo 'PHONEI_STREAM_UI_NO_RECOGNIZED_MARKER'
    if grep -Fq 'shortMsg=Process crashed' "$tmp/normalized.log"; then echo 'PHONEI_STREAM_UI_PROCESS_CRASH'; fi
fi
test "$status" -eq 0
test "$pass_count" -eq 1
test "$fail_count" -eq 0
test "$result_count" -eq 1
grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$tmp/normalized.log"
