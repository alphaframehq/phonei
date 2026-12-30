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
    java -jar "$ECJ" -1.8 -proc:none -encoding UTF-8 -classpath "$jar" -d "$out/classes" tests/emulator/*.java
else
    javac -source 8 -target 8 -encoding UTF-8 -classpath "$jar" -d "$out/classes" tests/emulator/*.java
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
if [[ ! "${ANDROID_SERIAL:-}" =~ ^emulator-[0-9]+$ ]]; then
    echo "Set ANDROID_SERIAL to an Android emulator, for example emulator-5554." >&2
    exit 1
fi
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
if [[ "${1:-}" = "--live-voice-only" || "${1:-}" = "--installed-stream-only" || "${1:-}" = "--routine-storage-only" || "${1:-}" = "--installed-tts-only" || "${1:-}" = "--core-lifecycle-only" ]]; then
    if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 &&
          "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]]; then
        echo "Refusing installed synthetic QA on a non-emulator." >&2; exit 1
    fi
fi
if [[ "${1:-}" = "--installed-tts-only" && "$api" != 36 ]]; then
    echo "Installed streaming TTS QA requires API36." >&2; exit 1
fi
if [[ "${1:-}" = "--core-lifecycle-only" && ( "$api" != 36 || "${PHONEI_CORE_LIFECYCLE_QA:-false}" != true ) ]]; then
    echo "Core lifecycle QA requires a disposable API36 emulator and PHONEI_CORE_LIFECYCLE_QA=true." >&2; exit 1
fi
adb install -r build/play.apk
adb shell pm clear com.phonei.app.dev
adb install -r -t "$out/test.apk"
if [ "${1:-}" = "--core-lifecycle-only" ]; then
    bash scripts/core-lifecycle-qa.sh --disposable-emulator
    exit 0
fi
if [ "${1:-}" = "--routine-storage-only" ]; then
    # This runner requires a dedicated QEMU debug package and clears every
    # synthetic profile; no alarm/device action/notification execute path.
    bash scripts/routine-storage-qa.sh --disposable-emulator
    exit 0
fi
if [ "${1:-}" = "--installed-tts-only" ]; then
    PHONEI_INSTALLED_TTS_QA=true bash scripts/run-phonei-stream-tts-emulator-qa.sh "$PWD" "$PWD/tests/streaming/qa_stream_tts_gateway_fixture.py"
    exit 0
fi
if [ "${1:-}" = "--installed-stream-only" ]; then
    PHONEI_INSTALLED_STREAM_QA=true bash scripts/run-phonei-stream-emulator-qa.sh "$PWD" "$PWD/tests/streaming/qa_stream_gateway_fixture.py"
    exit 0
fi
if [ "${1:-}" = "--live-voice-only" ]; then
    # Disposable emulator only. The fixture blocks when native on-device
    # speech recognition is unavailable; that must not count as success.
    status=0
    adb shell am instrument -w -r com.phonei.emulator.tests/com.phonei.emulator.PhoneiLiveVoiceSmoke | tee "$out/live-voice.log" || status=$?
    adb shell pm clear com.phonei.app.dev >/dev/null
    test "$status" -eq 0
    grep -Fq 'PHONEI_LIVE_VOICE_UI_PASS' "$out/live-voice.log"
    grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$out/live-voice.log"
    exit 0
fi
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
dev_failed=0
test "$status" -eq 0 && grep -Fq 'PHONEI_DEV_PROVIDER_PASS' "$out/dev-provider.log" && grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$out/dev-provider.log" || dev_failed=1

legacy_failed=0
case "$api" in
    26|27)
        # Separate dedicated lifecycle-only fixture, never a substitute for
        # the 4-case baseline or provider review/UID assertions above.
        if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 &&
              "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]]; then
            echo "Refusing legacy service QA on a non-emulator." >&2; exit 1
        fi
        adb shell pm clear com.phonei.app.dev
        status=0
        adb shell am instrument -w -r com.phonei.emulator.tests/com.phonei.emulator.LegacyWakeLifecycleSmoke | tee "$out/legacy-wake.log" || status=$?
        if [ "$status" -ne 0 ] || grep -Fq 'shortMsg=Process crashed' "$out/legacy-wake.log"; then
            bash scripts/print-emulator-crash.sh || true
        fi
        test "$status" -eq 0 && grep -Fq 'PHONEI_LEGACY_WAKE_PASS immediate_stop=true disappeared_channel=true foreground_alive=true' "$out/legacy-wake.log" && grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$out/legacy-wake.log" || legacy_failed=1
        adb shell pm clear com.phonei.app.dev >/dev/null
        ;;
esac
test "$baseline_failed" -eq 0 && test "$dev_failed" -eq 0 && test "$legacy_failed" -eq 0
