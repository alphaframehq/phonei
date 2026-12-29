#!/usr/bin/env python3
"""Independent QA: compare the reader SBOM, pinned JARs and APK resources (offline)."""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]
ASSETS = "assets/third-party/reader/"
PSL = "okhttp3/internal/publicsuffix/publicsuffixes.gz"
PSL_SOURCE = "https://raw.githubusercontent.com/square/okhttp/parent-4.12.1/okhttp/src/test/resources/okhttp3/internal/publicsuffix/public_suffix_list.dat"
LICENSES = ("Apache-2.0.txt", "MPL-2.0.txt", "NOTICE.txt")


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def coordinate(artifact):
    return ":".join(artifact[k] for k in ("group", "artifact", "version"))


def purl(artifact):
    return "pkg:maven/{group}/{artifact}@{version}".format(**artifact)


def read_manifest():
    lock = json.loads((ROOT / "deps/reader-lock.json").read_text())
    resources = json.loads((ROOT / "deps/reader-resource-lock.json").read_text())
    sbom = json.loads((ROOT / "deps/reader-sbom.cdx.json").read_text())
    require(lock["format"] == resources["format"] == 1, "unknown lock format")
    require(sbom["bomFormat"] == "CycloneDX" and sbom["specVersion"] == "1.5", "bad SBOM format")
    all_entries = {purl(a): a for a in lock["artifacts"]}
    runtime = {coordinate(a): a for a in lock["artifacts"] if a["runtime"]}
    components = {c["bom-ref"]: c for c in sbom["components"]}
    require(len(all_entries) == len(lock["artifacts"]), "duplicate dependency lock entries")
    require(len(components) == len(sbom["components"]), "duplicate SBOM components")
    psl_ref = "file:" + PSL
    require(set(components) == set(all_entries) | {psl_ref}, "SBOM does not match dependency lock")
    for ref, a in all_entries.items():
        c = components[ref]
        require(c["purl"] == ref and c["group"] == a["group"]
                and c["name"] == a["artifact"] and c["version"] == a["version"], "SBOM coordinate mismatch")
        require(c["hashes"] == [{"alg": "SHA-256", "content": a["sha256"]}], "SBOM JAR digest mismatch")
        require(c["licenses"] == [{"license": {"id": a["license"]}}], "SBOM license mismatch")
        require(c["scope"] == ("required" if a["runtime"] else "excluded"), "SBOM runtime scope mismatch")
        require(any(p["name"] == "phonei:reader:pom-sha256" and p["value"] == a["pom_sha256"]
                    for p in c["properties"]), "SBOM POM digest mismatch")
    resource_lock = resources["java_resources"]
    require(set(x["coordinate"] for x in resource_lock.values()) <= set(runtime), "unexpected resource origin")
    psl_component = components[psl_ref]
    require(psl_component["hashes"] == [{"alg": "SHA-256", "content": resource_lock[PSL]["sha256"]}]
            and psl_component["licenses"] == [{"license": {"id": "MPL-2.0"}}]
            and any(r["url"] == PSL_SOURCE for r in psl_component["externalReferences"]), "PSL source/license metadata mismatch")
    graph = {d["ref"]: d["dependsOn"] for d in sbom["dependencies"]}
    require(len(graph) == len(sbom["dependencies"]), "duplicate SBOM graph entries")
    require(set(graph) == set(components) | {"phonei-reader"}, "SBOM graph incomplete")
    require(all(set(v) <= set(components) for v in graph.values()), "unknown SBOM dependency")
    return runtime, resource_lock


def safe_zip(archive):
    names = archive.namelist()
    require(len(names) == len(set(names)), "duplicate ZIP entries")
    for name in names:
        path = PurePosixPath(name)
        require(not path.is_absolute() and ".." not in path.parts and "\\" not in name
                and str(path) == name.rstrip("/"), "unsafe ZIP member: " + name)
    return set(names)


def check_jars(directory, runtime, resource_lock):
    expected = {a["artifact"] + "-" + a["version"] + ".jar" for a in runtime.values()}
    require({p.name for p in directory.glob("*.jar")} == expected, "prepared runtime JAR set mismatch")
    rebuilt = {}
    for owner, a in runtime.items():
        jar = directory / (a["artifact"] + "-" + a["version"] + ".jar")
        data = jar.read_bytes()
        require(len(data) == a["bytes"] and sha(data) == a["sha256"], "runtime pin mismatch: " + jar.name)
        with zipfile.ZipFile(jar) as archive:
            for name in safe_zip(archive):
                if name.endswith("/") or name.endswith(".class") or name == "META-INF/MANIFEST.MF" or name.startswith("META-INF/versions/"):
                    continue
                require(name not in rebuilt, "duplicate JAR resource")
                rebuilt[name] = {"sha256": sha(archive.read(name)), "coordinate": owner}
    require(rebuilt == resource_lock, "resource inventory does not reproduce from locked runtime jars")
    print("Pinned runtime JARs and reproducible resource inventory verified")


def check_apk(path, resource_lock):
    with zipfile.ZipFile(path) as archive:
        names = safe_zip(archive)
        require("AndroidManifest.xml" in names, "missing Android manifest")
        require(not any(n.endswith((".class", ".jar")) for n in names), "unexpected raw class/JAR in APK")
        dex = {n for n in names if re.fullmatch(r"classes(?:[0-9]+)?\.dex", n)}
        require(dex and dex == {"classes.dex"} | {"classes%d.dex" % i for i in range(2, len(dex) + 1)},
                "DEX files missing or not contiguous")
        for name in dex:
            require(re.match(br"dex\n[0-9]{3}\x00", archive.read(name)[:8]), "invalid DEX header")
        for name, record in resource_lock.items():
            require(name in names and sha(archive.read(name)) == record["sha256"], "APK resource mismatch: " + name)
        for name in LICENSES:
            member = ASSETS + name
            require(member in names and archive.read(member) == (ROOT / member).read_bytes(), "APK license asset mismatch: " + member)
        notice = archive.read(ASSETS + "NOTICE.txt").decode()
        require(PSL_SOURCE in notice and "e8b273972eb5a70e888bd3e7d7c5b9b04e600a59d69def9136a74d70ae6fcdd3" in notice,
                "PSL source reference missing")
    print(path.name + ": " + str(len(resource_lock)) + " exact reader resources, DEX files and licenses verified")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", action="append", type=Path, default=[])
    parser.add_argument("--deps", type=Path, help="prepared reader-deps/jars directory")
    args = parser.parse_args()
    require(args.apk or args.deps, "provide one or more --apk files and/or --deps")
    runtime, resources = read_manifest()
    print("Reader SBOM and dependency lock agree")
    if args.deps:
        check_jars(args.deps, runtime, resources)
    for apk in args.apk:
        check_apk(apk, resources)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, zipfile.BadZipFile) as error:
        sys.exit("Reader packaging verification failed: " + str(error))
