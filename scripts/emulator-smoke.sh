#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT

bash build.sh
mkdir -p "$out/classes" "$out/dex"
if [ -n "${ECJ:-}" ]; then
    java -jar "$ECJ" -1.8 -proc:none -encoding UTF-8 -classpath "$jar" -d "$out/classes" tests/emulator/PhoneiSmoke.java tests/emulator/PhoneiUxSmoke.java tests/emulator/DevProviderSmoke.java
else
    javac -source 8 -target 8 -encoding UTF-8 -classpath "$jar" -d "$out/classes" tests/emulator/PhoneiSmoke.java tests/emulator/PhoneiUxSmoke.java tests/emulator/DevProviderSmoke.java
fi
"$tools/d8" --min-api 26 --lib "$jar" --output "$out/dex" "$out"/classes/com/phonei/emulator/*.class
"$tools/aapt2" link -I "$jar" --manifest tests/emulator/AndroidManifest.xml -o "$out/test-unsigned.apk"
(cd "$out/dex" && zip -q "$out/test-unsigned.apk" classes.dex)
"$tools/zipalign" -f 4 "$out/test-unsigned.apk" "$out/test-aligned.apk"
"$tools/apksigner" sign --ks build/debug.jks --ks-pass pass:android --out "$out/test.apk" "$out/test-aligned.apk"
"$tools/apksigner" verify "$out/test.apk"

if [ "${1:-}" = "--build-only" ]; then
    echo "App and emulator test packages verified."
    exit 0
fi
case "${ANDROID_SERIAL:-}" in
    emulator-*) ;;
    *) echo "Set ANDROID_SERIAL to an Android emulator, for example emulator-5554." >&2; exit 1 ;;
esac
adb wait-for-device
api=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
full_api=$(adb shell getprop ro.build.version.sdk_full | tr -d '\r')
build_id=$(adb shell getprop ro.build.id | tr -d '\r')
codename=$(adb shell getprop ro.build.version.codename | tr -d '\r')
printf 'Emulator API=%s full=%s build=%s codename=%s\n' "$api" "${full_api:-unavailable}" "$build_id" "$codename"
expected_api=${PHONEI_EXPECTED_EMULATOR_API:-}
if [ -n "$expected_api" ] && [ "$api" != "${expected_api%%.*}" ]; then
    echo "Expected emulator API $expected_api, found $api." >&2
    exit 1
fi
case "$expected_api" in
    *.*)
        if [ "$full_api" != "$expected_api" ]; then
            echo "Expected emulator API $expected_api, found ${full_api:-unavailable}." >&2
            exit 1
        fi
        ;;
esac
adb install -r build/play.apk
adb shell pm clear com.phonei.app.dev
adb install -r -t "$out/test.apk"
if [ "${1:-}" = "--ux-only" ]; then
    bash scripts/emulator-ux.sh
    exit 0
fi
status=0
adb shell am instrument -w -r com.phonei.emulator.tests/com.phonei.emulator.PhoneiSmoke | tee "$out/result.log" || status=$?
if [ "$status" -ne 0 ] || grep -Fq 'shortMsg=Process crashed' "$out/result.log"; then
    bash scripts/print-emulator-crash.sh || true
fi
baseline_failed=0
test "$status" -eq 0 && grep -Fq 'PHONEI_SMOKE_PASS cases=4' "$out/result.log" && grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$out/result.log" || baseline_failed=1

# Separate synthetic no-network developer provider profile: never Fetch/Test/Send.
# Always run from cleared app data even when another independent suite fails.
# Both suites must pass; this preserves failure while collecting all evidence.
adb shell pm clear com.phonei.app.dev
status=0
adb shell am instrument -w -r com.phonei.emulator.tests/com.phonei.emulator.DevProviderSmoke | tee "$out/dev-provider.log" || status=$?
if [ "$status" -ne 0 ] || grep -Fq 'shortMsg=Process crashed' "$out/dev-provider.log"; then
    bash scripts/print-emulator-crash.sh || true
fi
test "$status" -eq 0
grep -Fq 'PHONEI_DEV_PROVIDER_PASS' "$out/dev-provider.log"
grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$out/dev-provider.log"

test "$baseline_failed" -eq 0
