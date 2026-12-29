# Optional synthetic virtual-microphone lifecycle QA

The ninth installed API36 foreground-service test ran the emulator with `-noaudio` (GitHub Actions [52540961130](https://github.com/alphaframehq/phonei/actions/runs/52540961130)); Android emulator disables host microphone input by default. Production Phonei must fail closed if actual audio is silenced/unavailable. No test should weaken that behavior or claim an audio-disabled emulator proves actual capture.

This opt-in isolated CI/lab fixture uses the official local authenticated Android Emulator `EmulatorController.injectAudio` streaming RPC, with bounded procedural non-speech PCM16 in memory, no host microphone, file, network destination, voice recording, trained phrase, or user device. It tests actual Android AudioRecord/foreground service notification/lifecycle with a virtual nonzero signal, not actual utterance detection, screen-off/OEM accuracy, speaker authenticity or trained phrase performance. The normal app still requests/validates microphone and notification grants, shows ongoing Stop, and must release when stopped. Production source unchanged. Never use on a user or customer's emulator.

Official [AOSP audio injection sample](https://android.googlesource.com/platform/external/qemu/+/08aefd1f57c653d17e9ef972df9d82c978f7695c/android/android-grpc/python/samples/audio/inject_audio.py), [emulator controller proto incl. 300ms buffer, experimental real-time mode](https://android.googlesource.com/platform/external/qemu/+/refs/heads/emu-35-4-release/android/android-grpc/services/emulator-controller/proto/emulator_controller.proto), [gRPC security](https://android.googlesource.com/platform/external/qemu/+/0ad64c577d2304561b8dab72ab38d535a4c061a9/android/android-grpc/docs/README.md), and [emulator microphone default](https://developer.android.com/studio/run/emulator-extended-controls). SDK supplies matching proto under `$ANDROID_HOME/emulator/lib`.

## Isolated run prerequisites

- Dedicated runner, one fresh Android emulator (e.g. emulator-5554), app+test development packages installed, no personal data/host audio input.
- Launch without `-noaudio`. Keep host audio blocked (never `-allow-host-audio`). Use SDK supported authenticated loopback emulator control. AOSP documents `-grpc-use-token` (deprecated but used by Studio) for token-protected endpoint; do not pass `-grpc` alone, which can enable unprotected service on all interfaces. If SDK does not expose token-auth port, stop/report unavailable or use lab's approved JWT/TLS client path; do not disable security.
- Runner obtains exact SDK discovery file in emulator registration directory; matching `port.serial=5554`, `grpc.port`, and nonempty `grpc.token`. Do not print or upload file/token. Helper accepts only exact same-user, non-writable-by-others pid_NUMBER.ini or pid_NUMBER_info.ini, no symlink; checks one connected designated emulator, QEMU flags, dev package. Pass token only to local loopback with documented bearer header.
- Python gRPC/grpc-tools preinstalled as approved pinned CI tooling; generate bindings from exact SDK proto. No Android dependency.

```sh
python3 tests/emulator/synthetic_mic_fixture.py --self-test
tmp=$(mktemp -d)
include=$(python3 -c 'import grpc_tools, pathlib; print(pathlib.Path(grpc_tools.__file__).parent / "_proto")')
python3 -m grpc_tools.protoc -I"$ANDROID_HOME/emulator/lib" -I"$include" \
  --python_out="$tmp" --grpc_python_out="$tmp" "$ANDROID_HOME/emulator/lib/emulator_controller.proto"
export PYTHONPATH="$tmp"
export PHONEI_SYNTHETIC_EMULATOR_AUDIO=1
# DISCOVERY must be the exact SDK registration file obtained by the runner, not a guessed path/token.
python3 tests/emulator/synthetic_mic_fixture.py --serial emulator-5554 --discovery "$DISCOVERY" --seconds 90 > "$tmp/audio.log" 2>&1 &
fixture_pid=$!
trap 'kill "$fixture_pid" 2>/dev/null || true; wait "$fixture_pid" 2>/dev/null || true; rm -rf "$tmp"' EXIT
# Poll up to 8s for CHANNEL_READY; if process terminates early or UNAVAILABLE report unavailable.
# Actual existing background-wake profile setup (fresh app data, light, 1.0 font).
adb -s emulator-5554 shell am instrument -w -r -e profile background-wake com.phonei.emulator.tests/com.phonei.emulator.PhoneiUxSmoke
# Require actual LISTENING + foreground service persists in background + actual notification Stop + no rearm.
# RUNTIME_UNAVAILABLE is not a winning virtual-mic service result. Missing proof is fail/unavailable.
# Stop fixture promptly after profile; never keep running for other app/permission tests.
```

CHANNEL_READY is only channel connection, not proof mic delivered samples. RPC may report unavailable (FAILED_PRECONDITION if another input registered, authentication unavailable, no virtual audio backend, etc.); do not retry with host audio or disable security. Harness is feasibility, not claim this exact CI runner has working authenticated gRPC/virtual mic. Required acceptance is installed Phonei UI + actual foreground service/notification state. Record helper status without token, no screenshots of unrelated apps, no synthetic signal interpreted as a wake. Source self-test verifies generated PCM packet shape/nonzero range only, no actual emulator connection.
