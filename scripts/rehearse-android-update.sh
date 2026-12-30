#!/usr/bin/env bash
# Dedicated GitHub Actions emulator and disposable signing material only.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."

[[ "${GITHUB_ACTIONS:-}" = true && "${GITHUB_REF:-}" = refs/heads/work/phonei-production-readiness ]]
[[ "${GITHUB_SHA:-}" =~ ^[0-9a-f]{40}$ && "$(git rev-parse HEAD)" = "$GITHUB_SHA" ]]
case "${ANDROID_SERIAL:-}" in
    emulator-*) ;;
    *) echo "Disposable Android emulator required." >&2; exit 1;;
esac
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ||
   "$(adb shell getprop ro.boot.qemu | tr -d '\r')" = 1 ]]
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 36 ]]
app=com.phonei.app.direct
test_package=com.phonei.release.tests
for package in "$app" "$test_package"; do
    if adb shell pm path "$package" | grep -q '^package:'; then
        echo "Expected a fresh emulator for signed update rehearsal." >&2
        exit 1
    fi
done

sdk="${ANDROID_HOME:?Set the verified Android SDK path}"
tools="$sdk/build-tools/36.0.0"
platform="$sdk/platforms/android-36/android.jar"
work=$(mktemp -d "${RUNNER_TEMP:?Set the private runner directory}/phonei-update.XXXXXX")
installed_app=false installed_test=false
cleanup() {
    if "$installed_test"; then adb uninstall "$test_package" >/dev/null 2>&1 || true; fi
    if "$installed_app"; then adb uninstall "$app" >/dev/null 2>&1 || true; fi
    rm -rf -- "$work"
}
trap cleanup EXIT

unset PHONEI_READER_DEPS_CACHE
python3 scripts/reader-deps.py prepare "$work/reader"
build_unsigned() {
    local code=$1
    python3 build-parity/prepare.py --repo "$PWD" --commit "$GITHUB_SHA" \
        --out "$work/source-$code" --reader-cache "$work/reader/jars" \
        --version-code "$code" --version-name "0.$code.0"
    python3 "$work/source-$code/build-parity/legacy_unsigned.py" \
        --project "$work/source-$code/build-parity" --sdk "$sdk" \
        --java-home "${JAVA_HOME:?Set the verified JDK path}" --out "$work/output-$code"
    python3 "$work/source-$code/build-parity/verify.py" \
        --project "$work/source-$code/build-parity" --sdk "$sdk" \
        --play "$work/output-$code/play-unsigned.apk" \
        --direct "$work/output-$code/direct-unsigned.apk"
}
build_unsigned 4
build_unsigned 5
python3 scripts/build-play-bundle.py --apk "$work/output-4/play-unsigned.apk" \
    --aapt2 "$tools/aapt2" --bundletool "${PHONEI_BUNDLETOOL:?Set the verified bundletool path}" \
    --out "$work/play-evidence.aab"

mkdir "$work/classes" "$work/dex"
javac -encoding UTF-8 -source 8 -target 8 -classpath "$platform" \
    -d "$work/classes" tests/release/InstalledReleaseSmoke.java
"$tools/d8" --min-api 26 --lib "$platform" --output "$work/dex" \
    "$work"/classes/com/phonei/release/*.class
"$tools/aapt2" link -I "$platform" --manifest tests/release/AndroidManifest.xml \
    -o "$work/test-unsigned.apk"
(cd "$work/dex" && zip -q "$work/test-unsigned.apk" classes.dex)
"$tools/zipalign" -f 4 "$work/test-unsigned.apk" "$work/test-aligned.apk"

PHONEI_REHEARSAL_KS_PASS=$(openssl rand -hex 24)
export PHONEI_REHEARSAL_KS_PASS
for signer in enrolled foreign; do
    keytool -genkeypair -alias fixture -keyalg RSA -keysize 2048 -validity 2 \
        -dname "CN=Phonei emulator update fixture $signer" -storetype PKCS12 \
        -keystore "$work/$signer.p12" -storepass:env PHONEI_REHEARSAL_KS_PASS >/dev/null
done
sign_apk() {
    local signer=$1 input=$2 output=$3
    "$tools/apksigner" sign --ks "$work/$signer.p12" --ks-key-alias fixture \
        --ks-pass env:PHONEI_REHEARSAL_KS_PASS --out "$output" "$input"
    "$tools/apksigner" verify --min-sdk-version 26 "$output"
}
sign_apk enrolled "$work/output-4/direct-unsigned.apk" "$work/baseline.apk"
sign_apk enrolled "$work/output-5/direct-unsigned.apk" "$work/upgrade.apk"
sign_apk foreign "$work/output-5/direct-unsigned.apk" "$work/foreign.apk"
sign_apk enrolled "$work/test-aligned.apk" "$work/test.apk"
unset PHONEI_REHEARSAL_KS_PASS

fingerprint() {
    local digest
    digest=$("$tools/apksigner" verify --print-certs "$1" |
        awk -F': ' '/^Signer #1 certificate SHA-256 digest:/{print $2}')
    [[ "$digest" =~ ^[0-9a-fA-F]{64}$ ]] || return 1
    printf '%s\n' "$digest"
}
baseline_cert=$(fingerprint "$work/baseline.apk")
upgrade_cert=$(fingerprint "$work/upgrade.apk")
foreign_cert=$(fingerprint "$work/foreign.apk")
test_cert=$(fingerprint "$work/test.apk")
[[ "$baseline_cert" = "$upgrade_cert" && "$baseline_cert" = "$test_cert" &&
    "$baseline_cert" != "$foreign_cert" ]]

probe() {
    local phase=$1 version=$2 status=0
    adb shell am instrument -w -r -e phase "$phase" -e expected_version "$version" \
        "$test_package/com.phonei.release.InstalledReleaseSmoke" >"$work/probe.log" || status=$?
    tr -d '\r' <"$work/probe.log" | sed 's/^INSTRUMENTATION_RESULT: stream=//' >"$work/probe-normalized.log"
    grep -E '^PHONEI_RELEASE_UPDATE_PROBE_(PASS phase=(seed|check) version=[45]|FAIL checkpoint=(fixture|installed_package|private_data|home|gateway_entry|gateway_form))$|^INSTRUMENTATION_CODE: -?[0-9]+$' \
        "$work/probe-normalized.log" || true
    [[ "$status" = 0 ]]
    [[ "$(grep -c "^PHONEI_RELEASE_UPDATE_PROBE_FAIL " "$work/probe-normalized.log" || true)" = 0 ]]
    [[ "$(grep -Fxc "PHONEI_RELEASE_UPDATE_PROBE_PASS phase=$phase version=$version" "$work/probe-normalized.log")" = 1 ]]
    [[ "$(grep -Ec '^INSTRUMENTATION_CODE: -?[0-9]+$' "$work/probe-normalized.log")" = 1 ]]
    grep -Fxq 'INSTRUMENTATION_CODE: -1' "$work/probe-normalized.log"
}
expect_rejected_update() {
    local apk=$1 status_code=$2
    if adb install -r "$apk" >"$work/rejected.log" 2>&1; then
        echo "An incompatible Android update was accepted." >&2
        return 1
    fi
    if ! grep -Fq "$status_code" "$work/rejected.log"; then
        printf 'Expected Android install failure %s.\n' "$status_code" >&2
        return 1
    fi
    printf 'Android rejected update with %s.\n' "$status_code"
}

adb install "$work/baseline.apk"
installed_app=true
adb install -t "$work/test.apk"
installed_test=true
probe seed 4
expect_rejected_update "$work/foreign.apk" INSTALL_FAILED_UPDATE_INCOMPATIBLE
probe check 4
adb install -r "$work/upgrade.apk"
probe check 5
expect_rejected_update "$work/baseline.apk" INSTALL_FAILED_VERSION_DOWNGRADE
probe check 5
printf '%s\n' 'PHONEI_ANDROID_SIGNED_UPDATE_REHEARSAL_PASS direct=true non_debuggable=true data_preserved=true wrong_signer_rejected=true downgrade_rejected=true'
