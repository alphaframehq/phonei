"""Create non-release overlay from an exact local public candidate; never modify checkout."""
from pathlib import Path
import argparse, subprocess, tarfile, io, re
p=argparse.ArgumentParser()
p.add_argument("repo",type=Path);p.add_argument("sha");p.add_argument("destination",type=Path)
a=p.parse_args()
if not re.fullmatch(r"[0-9a-f]{40}",a.sha):raise SystemExit("Require exact immutable commit")
if a.destination.exists():raise SystemExit("Refuse existing overlay destination")
if a.repo.resolve() in a.destination.resolve().parents:raise SystemExit("Overlay must be outside repository")
archive=subprocess.check_output(["git","-C",str(a.repo),"archive","--format=tar",a.sha])
a.destination.mkdir(mode=0o700)
with tarfile.open(fileobj=io.BytesIO(archive),mode="r:") as tar:tar.extractall(a.destination,filter="data")
base=a.destination/"src/com/phonei/app"
for name in ("DevProviderDialog.java","DevProviderSession.java"):
    target=base/name;src=target.read_text()
    if name=="DevProviderSession.java":
        # The legacy build's pure Java unit phase must compile the unchanged
        # provider session (no Android Context dependency); Android compile
        # below uses the QA overlay source. Never skip the original pure gates.
        pristine=a.destination/"qa-original"
        pristine.mkdir()
        (pristine/name).write_text(src)
    if src.count("DevProviderClient.Network::new")!=1:raise SystemExit("Provider factory changed; re-review exact overlay")
    target.write_text(src.replace("DevProviderClient.Network::new","ProviderQaExchange::new"))
build=a.destination/"build.sh"
script=build.read_text()
needle="src/com/phonei/app/DevProviderSession.java"
if script.count(needle)!=1:raise SystemExit("Pure build compiler source wiring changed; re-review")
script=script.replace(needle,"qa-original/DevProviderSession.java")
shebang="#!/usr/bin/env bash\n"
if not script.startswith(shebang):raise SystemExit("Build shell shebang changed")
script=shebang+'[ "${PHONEI_PROVIDER_PICKER_QA:-false}" = true ] || { echo "QA overlay only" >&2; exit 1; }\n'+script[len(shebang):]
build.write_text(script)
target=base/"ProviderQaExchange.java"
if target.exists():raise SystemExit("Unexpected QA class in candidate")
target.write_text(Path(__file__).with_name("ProviderQaExchange.java").read_text())
# Only the scratch overlay receives the native fixture and its exact invocation.
assets=Path(__file__).parent
native=a.destination/"tests/emulator/DevProviderPickerSmoke.java"
if native.exists():raise SystemExit("Fixture must not be part of normal app checkout")
native.write_text((assets/native.name).read_text())
manifest=a.destination/"tests/emulator/AndroidManifest.xml";m=manifest.read_text()
if m.count("</manifest>")!=1:raise SystemExit("Manifest changed")
m=m.replace("</manifest>",'    <instrumentation android:name="com.phonei.emulator.DevProviderPickerSmoke"\n        android:targetPackage="com.phonei.app.dev"\n        android:label="Phonei synthetic native provider picker QA"/>\n</manifest>');manifest.write_text(m)
fixture_dir=a.destination/"tests/provider-qa-private";fixture_dir.mkdir()
for name in ("provider-loopback-fixture.py","run-phonei-provider-picker-emulator-qa.sh"):
    (fixture_dir/name).write_text((assets/name).read_text())
runner=a.destination/"scripts/emulator-smoke.sh";r=runner.read_text()
if not r.startswith(shebang):raise SystemExit("Runner shell shebang changed")
r=shebang+'[[ "${1:-}" = "--provider-picker-only" && "${PHONEI_PROVIDER_PICKER_QA:-false}" = true ]] || { echo "QA overlay only" >&2; exit 1; }\n'+r[len(shebang):]
anchor='adb install -r build/play.apk\n'
if r.count(anchor)!=1:raise SystemExit("Emulator install boundary changed")
r=r.replace(anchor,'''case "${ANDROID_SERIAL:-}" in emulator-*) ;; *) exit 1;; esac
[[ "$api" = 36 ]] || { echo "Provider picker QA requires API36" >&2; exit 1; }
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 && "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]]; then exit 1; fi
'''+anchor)
anchor='adb install -r -t "$out/test.apk"\n'
if r.count(anchor)!=1:raise SystemExit("Emulator test install boundary changed")
r=r.replace(anchor,anchor+'bash tests/provider-qa-private/run-phonei-provider-picker-emulator-qa.sh "$PWD" "$PWD/tests/provider-qa-private/provider-loopback-fixture.py"\nexit 0\n')
runner.write_text(r)
# Dedicated overlay app APKs are test fixtures only. Ensure the ordinary public source tree remains unchanged.
(a.destination/"QA-OVERLAY-DO-NOT-RELEASE.txt").write_text("Provider Exchange test-only replacements. Never publish or sign as release.\n")
print("PHONEI_PROVIDER_QA_OVERLAY_READY",a.sha)
