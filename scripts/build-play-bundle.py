#!/usr/bin/env python3
"""Build and validate an unsigned Play bundle from the verified Play APK comparator."""
import argparse
import hashlib
from pathlib import Path, PurePosixPath
import re
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

BUNDLETOOL_SHA256 = "a099cfa1543f55593bc2ed16a70a7c67fe54b1747bb7301f37fdfd6d91028e29"
ANDROID = "{http://schemas.android.com/apk/res/android}"
DEX = re.compile(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex")


def checked(command):
    return subprocess.run(command, check=True, text=True, capture_output=True, timeout=90).stdout


def entries(archive):
    names = [info.filename for info in archive.infolist() if not info.is_dir()]
    if len(names) != len(set(names)):
        raise ValueError("Duplicate ZIP member")
    for name in names:
        path = PurePosixPath(name)
        if path.is_absolute() or ".." in path.parts or str(path) != name or "\\" in name:
            raise ValueError("Invalid ZIP member")
    return names


def module_zip(apk, proto, module):
    with zipfile.ZipFile(apk) as original, zipfile.ZipFile(proto) as compiled:
        output = {}
        compiled_names = set(entries(compiled))
        for fixed, path in (("AndroidManifest.xml", "manifest/AndroidManifest.xml"),
                            ("resources.pb", "resources.pb")):
            output[path] = compiled.read(fixed)
        for name in entries(original):
            if name in ("AndroidManifest.xml", "resources.arsc"):
                continue
            if name.startswith("res/"):
                if name not in compiled_names:
                    raise ValueError("AAPT2 conversion dropped a resource")
                output[name] = compiled.read(name)
            elif name.startswith("assets/"):
                output[name] = original.read(name)
            elif DEX.fullmatch(name):
                output["dex/" + name] = original.read(name)
            else:
                # The APK is the exact unsigned comparator already checked for
                # signature material and the locked Java reader resources.
                output["root/" + name] = original.read(name)
    if "dex/classes.dex" not in output or "assets/ui_catalog.json" not in output:
        raise ValueError("Missing base DEX or UI catalog")
    with zipfile.ZipFile(module, "x", compression=zipfile.ZIP_DEFLATED) as target:
        for name in sorted(output):
            target.writestr(name, output[name])
    return {name: hashlib.sha256(data).digest() for name, data in output.items()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--aapt2", type=Path, required=True)
    parser.add_argument("--bundletool", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    if args.out.exists() or args.out.is_symlink():
        raise ValueError("Expected a new bundle output")
    with args.bundletool.open("rb") as raw:
        if hashlib.file_digest(raw, "sha256").hexdigest() != BUNDLETOOL_SHA256:
            raise ValueError("Unreviewed bundletool bytes")
    cli = ["java", "-jar", str(args.bundletool)]
    with tempfile.TemporaryDirectory(prefix="phonei-play-module-") as path:
        proto = Path(path) / "proto.apk"
        module = Path(path) / "base.zip"
        checked([str(args.aapt2), "convert", "--output-format", "proto", "-o", str(proto), str(args.apk)])
        members = module_zip(args.apk, proto, module)
        checked([*cli, "build-bundle", "--modules=" + str(module), "--output=" + str(args.out)])
    checked([*cli, "validate", "--bundle=" + str(args.out)])
    manifest = ET.fromstring(checked([*cli, "dump", "manifest", "--bundle=" + str(args.out), "--module=base"]))
    app, sdk = manifest.find("application"), manifest.find("uses-sdk")
    if (manifest.attrib.get("package") != "com.phonei.app" or manifest.attrib.get(ANDROID + "versionCode") != "4"
            or app is None or app.attrib.get(ANDROID + "debuggable", "false") != "false"
            or sdk is None or sdk.attrib.get(ANDROID + "minSdkVersion") != "26"
            or sdk.attrib.get(ANDROID + "targetSdkVersion") != "36"):
        raise ValueError("Unexpected Play bundle identity, version, SDK or debug flag")
    with zipfile.ZipFile(args.out) as bundle:
        names = entries(bundle)
        if any(n.upper().startswith("META-INF/") and n.upper().endswith((".SF", ".RSA", ".DSA", ".EC")) for n in names):
            raise ValueError("Expected an unsigned bundle")
        # Manifest and resource table may be normalized by bundletool. The app
        # code, assets, and Java resources are expected to stay byte-identical.
        for name, digest in members.items():
            if name.startswith(("dex/", "assets/", "root/")):
                if hashlib.sha256(bundle.read("base/" + name)).digest() != digest:
                    raise ValueError("Play bundle changed compiled code, assets or Java resources")
    print("PHONEI_UNSIGNED_PLAY_BUNDLE_PASS package=com.phonei.app min_sdk=26 target_sdk=36 version_code=4")


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as error:
        raise SystemExit(error.stderr.strip() or str(error)) from None
