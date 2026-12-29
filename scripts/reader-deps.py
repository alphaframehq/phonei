#!/usr/bin/env python3
"""Resolve no dynamic dependencies: prepare exact locked reader jars and APK resources."""
import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import sys
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
LOCK = ROOT / "deps" / "reader-lock.json"
BASE = "https://repo.maven.apache.org/maven2/"
LICENSE_DIR = "assets/third-party/reader/"
REQUIRED_NOTICES = ("Apache-2.0.txt", "MPL-2.0.txt", "NOTICE.txt")


def runtime_entries():
    lock = json.loads(LOCK.read_text(encoding="utf-8"))
    if lock["format"] != 1 or lock["source"] != BASE:
        raise ValueError("unknown reader dependency lock")
    return [x for x in lock["artifacts"] if x["runtime"]]


def filename(entry):
    return entry["artifact"] + "-" + entry["version"] + ".jar"


def verify(data, entry):
    if len(data) != entry["bytes"] or hashlib.sha256(data).hexdigest() != entry["sha256"]:
        raise ValueError("locked reader dependency mismatch: " + filename(entry))
    return data


def verified_jar(directory, entry, fetch=False):
    name = filename(entry)
    path = directory / "jars" / name
    if path.exists():
        return verify(path.read_bytes(), entry)
    if not fetch:
        raise ValueError("reader dependency was not prepared: " + name)
    cache = os.environ.get("PHONEI_READER_DEPS_CACHE")
    if cache:
        data = verify((Path(cache) / name).read_bytes(), entry)
    else:
        url = BASE + entry["group"].replace(".", "/") + "/" + entry["artifact"] + "/" + entry["version"] + "/" + name
        with urllib.request.urlopen(url, timeout=30) as response:
            if response.geturl() != url:
                raise ValueError("reader dependency redirected")
            data = verify(response.read(entry["bytes"] + 1), entry)
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(".part")
    temporary.write_bytes(data)
    temporary.replace(path)
    return data


def safe_name(name):
    p = PurePosixPath(name)
    if p.is_absolute() or not p.parts or ".." in p.parts or "\\" in name or str(p) != name.rstrip("/"):
        raise ValueError("unsafe dependency archive member: " + name)


def members(data):
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        names = set()
        for info in archive.infolist():
            if info.is_dir():
                continue
            name = info.filename
            safe_name(name)
            if name in names:
                raise ValueError("duplicate dependency archive member: " + name)
            names.add(name)
            yield name, archive.read(info)


def entry_info(name):
    # Fixed timestamps and permissions for generated staging archives.
    info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
    info.compress_type = zipfile.ZIP_DEFLATED
    info.external_attr = 0o100644 << 16
    return info


def program_class(name):
    return name.endswith(".class") and name != "module-info.class" and not name.startswith("META-INF/versions/")


def prepare(directory):
    directory = directory.resolve()
    classes = directory / "classes"
    classes.mkdir(parents=True, exist_ok=True)
    seen = set()
    paths = []
    for entry in runtime_entries():
        jar = verified_jar(directory, entry, fetch=True)
        paths.append(str(directory / "jars" / filename(entry)))
        class_members = [(name, content) for name, content in members(jar) if program_class(name)]
        if not class_members:
            raise ValueError("runtime jar has no program classes: " + filename(entry))
        with zipfile.ZipFile(classes / filename(entry), "w") as output:
            for name, content in sorted(class_members):
                if name in seen:
                    raise ValueError("duplicate runtime class: " + name)
                seen.add(name)
                output.writestr(entry_info(name), content)
    print(os.pathsep.join(paths))


def java_resources(directory):
    resources = {}
    for entry in runtime_entries():
        jar = verified_jar(directory, entry)
        for name, data in members(jar):
            if name.endswith(".class") or name == "META-INF/MANIFEST.MF" or name.startswith("META-INF/versions/"):
                continue
            if name in resources:
                raise ValueError("duplicate Java resource: " + name)
            resources[name] = data
    return resources


def package(directory, dex_directory, apk):
    resources = java_resources(directory)
    required = {"okhttp3/internal/publicsuffix/publicsuffixes.gz", "okhttp3/internal/publicsuffix/NOTICE",
                "kotlin/kotlin.kotlin_builtins"}
    if not required.issubset(resources):
        raise ValueError("reader runtime resource missing")
    dex_files = list(dex_directory.glob("classes*.dex"))
    dex_names = {p.name for p in dex_files}
    if not dex_names or dex_names != {"classes.dex"} | {"classes%d.dex" % i for i in range(2, len(dex_names) + 1)}:
        raise ValueError("noncontiguous DEX output")
    payload = dict(resources)
    for path in dex_files:
        if path.name in payload:
            raise ValueError("DEX/resource collision")
        content = path.read_bytes()
        if not re.match(br"dex\n[0-9]{3}\x00", content):
            raise ValueError("bad DEX header")
        payload[path.name] = content

    with zipfile.ZipFile(apk, "a") as output:
        existing = set(output.namelist())
        if len(existing) != len(output.namelist()) or "AndroidManifest.xml" not in existing:
            raise ValueError("invalid initial APK")
        for name in REQUIRED_NOTICES:
            if LICENSE_DIR + name not in existing:
                raise ValueError("reader license asset missing: " + name)
            # The APK must include the exact reviewed license/notice assets.
            if output.read(LICENSE_DIR + name) != (ROOT / LICENSE_DIR / name).read_bytes():
                raise ValueError("reader license asset mismatch: " + name)
        overlap = existing.intersection(payload)
        if overlap:
            raise ValueError("APK resource collision: " + sorted(overlap)[0])
        for name, content in sorted(payload.items()):
            output.writestr(entry_info(name), content)


if __name__ == "__main__":
    try:
        if len(sys.argv) == 3 and sys.argv[1] == "prepare":
            prepare(Path(sys.argv[2]))
        elif len(sys.argv) == 5 and sys.argv[1] == "package":
            package(Path(sys.argv[2]), Path(sys.argv[3]), Path(sys.argv[4]))
        else:
            raise ValueError("usage: reader-deps.py prepare DIR | package DIR DEX_DIR APK")
    except (ValueError, OSError, zipfile.BadZipFile) as error:
        sys.exit("reader dependency error: " + str(error))
