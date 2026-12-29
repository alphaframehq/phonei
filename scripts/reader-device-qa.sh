#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

mode="${1:-}"
if [ "$#" -ne 1 ] || { [ "$mode" != "--build-only" ] && [ "$mode" != "--run" ] && [ "$mode" != "--run-positive" ] && [ "$mode" != "--run-positive-unsupported" ]; }; then
    echo "Usage: scripts/reader-device-qa.sh --build-only | --run | --run-positive | --run-positive-unsupported" >&2
    exit 1
fi
tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT

if [ "$mode" = "--run" ] || [ "$mode" = "--run-positive" ] || [ "$mode" = "--run-positive-unsupported" ]; then
    # Require explicit, nonsecret, operator-controlled URLs; no default web target.
    python3 - "$mode" <<'PY'
import os, re, sys
from urllib.parse import urlsplit
if sys.argv[1] in ("--run-positive", "--run-positive-unsupported"):
    def immutable_fixture(key, filename):
        value = os.environ.get(key, "")
        return re.fullmatch(r"https://raw\.githubusercontent\.com/alphaframehq/phonei/[0-9a-f]{40}/tests/reader-device/fixtures/" + re.escape(filename), value)
    if not immutable_fixture("PHONEI_QA_VALID_URL", "valid.html"):
        raise SystemExit("Positive mode requires the explicit immutable raw repository fixture URL")
    if sys.argv[1] == "--run-positive-unsupported" and not immutable_fixture("PHONEI_QA_UNSUPPORTED_URL", "unsupported.png"):
        raise SystemExit("Unsupported mode requires the explicit immutable raw repository PNG fixture URL")
    sys.exit(0)
keys = ("PHONEI_QA_VALID_URL", "PHONEI_QA_REDIRECT_URL", "PHONEI_QA_UNSUPPORTED_URL")
values = [os.environ.get(k, "") for k in keys]
hosts = set()
paths = set()
for value in values:
    if not re.fullmatch(r"https://(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?::443)?(?:/[A-Za-z0-9][A-Za-z0-9._~-]*)+", value):
        raise SystemExit("Set three controlled fixture URLs (HTTPS public hostname, simple path, no credentials/query)")
    if len(value) > 1000:
        raise SystemExit("Fixture URL too long")
    parsed = urlsplit(value)
    hosts.add(parsed.hostname.lower())
    paths.add(parsed.path)
if len(hosts) != 1 or len(paths) != 3:
    raise SystemExit("Supply three distinct public fixture paths on one controlled host")
PY
    case "${ANDROID_SERIAL:-}" in
        emulator-*) ;;
        *) echo "Set ANDROID_SERIAL to a dedicated Android emulator." >&2; exit 1 ;;
    esac
    if [ "${PHONEI_READER_QA_RESET_DEV:-}" != 1 ]; then
        echo "This test resets com.phonei.app.dev on the emulator. Set PHONEI_READER_QA_RESET_DEV=1 to authorize." >&2; exit 1
    fi
    adb wait-for-device
    if [ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 ] &&
       [ "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]; then
        echo "Refusing to reset a non-emulator device." >&2; exit 1
    fi
    # Fresh installed app for the actual run; no device tests during --build-only.
    bash build.sh
elif [ ! -f build/play.apk ] || [ ! -f build/direct.apk ] || [ ! -f build/debug.jks ]; then
    bash build.sh
fi

python3 tests/reader/verify_reader_packaging.py --apk build/play.apk --apk build/direct.apk
mkdir -p "$out/classes" "$out/dex"
if [ -n "${ECJ:-}" ]; then
    java -jar "$ECJ" -1.8 -proc:none -encoding UTF-8 -classpath "$jar" -d "$out/classes" tests/reader-device/ReaderDeviceQa.java
else
    javac -source 8 -target 8 -encoding UTF-8 -classpath "$jar" -d "$out/classes" tests/reader-device/ReaderDeviceQa.java
fi
"$tools/d8" --thread-count 2 --min-api 26 --lib "$jar" --output "$out/dex" "$out"/classes/com/phonei/reader/qa/*.class
"$tools/aapt2" link -I "$jar" --manifest tests/reader-device/AndroidManifest.xml -o "$out/test-unsigned.apk"
(cd "$out/dex" && zip -q "$out/test-unsigned.apk" classes*.dex)
"$tools/zipalign" -f 4 "$out/test-unsigned.apk" "$out/test-aligned.apk"
"$tools/apksigner" sign --ks build/debug.jks --ks-pass pass:android --out "$out/test.apk" "$out/test-aligned.apk"
cert() { "$tools/apksigner" verify --print-certs "$1" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'; }
test_cert=$(cert "$out/test.apk")
app_cert=$(cert build/play.apk)
test -n "$test_cert" && test "$test_cert" = "$app_cert"
"$tools/zipalign" -c 4 "$out/test.apk"
if [ "$mode" = "--build-only" ]; then
    echo "Reader QA test package verified; device/public HTTPS cases not run."
    exit 0
fi

adb shell getprop ro.build.version.sdk
adb install -r build/play.apk
adb shell pm clear com.phonei.app.dev
adb install -r -t "$out/test.apk"
run_instrumentation() {
    local status=0
    adb shell am instrument -w -r "$@" | tee "$out/result.log" || status=$?
    if [ "$status" -ne 0 ] || grep -Fq 'shortMsg=Process crashed' "$out/result.log"; then
        bash scripts/print-emulator-crash.sh || true
    fi
    test "$status" -eq 0
}
if [ "$mode" = "--run-positive" ]; then
    run_instrumentation -e mode positive -e valid_url "$PHONEI_QA_VALID_URL" \
        com.phonei.reader.qa/com.phonei.reader.qa.ReaderDeviceQa
    grep -Fxq 'PHONEI_READER_QA_PASS cases=2' "$out/result.log"
elif [ "$mode" = "--run-positive-unsupported" ]; then
    run_instrumentation -e mode positive_unsupported \
        -e valid_url "$PHONEI_QA_VALID_URL" -e unsupported_url "$PHONEI_QA_UNSUPPORTED_URL" \
        com.phonei.reader.qa/com.phonei.reader.qa.ReaderDeviceQa
    grep -Fxq 'PHONEI_READER_QA_PASS cases=3' "$out/result.log"
else
    run_instrumentation -e mode all \
        -e valid_url "$PHONEI_QA_VALID_URL" \
        -e redirect_url "$PHONEI_QA_REDIRECT_URL" \
        -e unsupported_url "$PHONEI_QA_UNSUPPORTED_URL" \
        com.phonei.reader.qa/com.phonei.reader.qa.ReaderDeviceQa
    grep -Fxq 'PHONEI_READER_QA_PASS cases=4' "$out/result.log"
fi
grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$out/result.log"
