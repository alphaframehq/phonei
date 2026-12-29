#!/usr/bin/env python3
"""Prepare only an exact tracked source snapshot, offline with verified reader jars."""
import argparse
import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import sys
import tarfile
import xml.etree.ElementTree as ET

HERE = Path(__file__).resolve().parent
ANDROID = "{http://schemas.android.com/apk/res/android}"
ET.register_namespace("android", ANDROID[1:-1])
SOURCE = ["AndroidManifest.xml", "src", "res", "assets", "deps",
          "scripts/reader-deps.py", "scripts/ui_catalog.py",
          "tests/reader/verify_reader_packaging.py"]
DIST_SHA = "20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78"

def require(condition, reason):
    if not condition:
        raise ValueError(reason)

def sha(data):
    return hashlib.sha256(data).hexdigest()

def source_archive(repo, commit):
    require(re.fullmatch("[0-9a-f]{40}", commit), "require full lowercase commit SHA")
    actual = subprocess.check_output(["git", "-C", str(repo), "rev-parse", commit+"^{commit}"], text=True).strip()
    require(actual == commit, "not exact source commit")
    return subprocess.check_output(["git", "-C", str(repo), "archive", "--format=tar", commit, *SOURCE])

def extract_source(data, output):
    seen = set()
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:") as archive:
        for member in archive:
            name = member.name.rstrip("/")
            p = PurePosixPath(name)
            require(name and not p.is_absolute() and ".." not in p.parts and "\\" not in name
                    and str(p) == name and name not in seen, "unsafe archive entry")
            require(member.isfile() or member.isdir(), "source archive links/special files forbidden")
            seen.add(name)
            target = output.joinpath(*p.parts)
            if member.isdir():
                target.mkdir(parents=True, exist_ok=True)
            else:
                target.parent.mkdir(parents=True, exist_ok=True)
                with archive.extractfile(member) as content, target.open("xb") as file:
                    shutil.copyfileobj(content, file)

def manifest(source, dest, code, name):
    tree = ET.parse(source)
    root = tree.getroot()
    require(root.tag == "manifest" and root.attrib.get("package") == "com.phonei.app",
            "unexpected source package")
    require(root.find("uses-sdk").attrib.get(ANDROID+"minSdkVersion") == "26"
            and root.find("uses-sdk").attrib.get(ANDROID+"targetSdkVersion") == "36", "SDK contract changed")
    app = root.find("application")
    require(app is not None and app.attrib.get(ANDROID+"allowBackup") == "false"
            and app.attrib.get(ANDROID+"usesCleartextTraffic") == "false"
            and app.attrib.get(ANDROID+"debuggable","false") == "false", "source security flags changed")
    require(code > int(root.attrib[ANDROID+"versionCode"]), "candidate code must exceed tracked dev version")
    # Gradle owns package id and version; no mutation of tracked original manifest.
    for attr in ("package", ANDROID+"versionCode", ANDROID+"versionName"):
        del root.attrib[attr]
    tree.write(dest/"manifest.xml", encoding="utf-8", xml_declaration=True)
    # Independent legacy-toolchain comparator: only identity/version and debug
    # fields differ; all source components, permissions and backup rules persist.
    root.set("package", "com.phonei.app")
    root.set(ANDROID+"versionCode", str(code))
    root.set(ANDROID+"versionName", name)
    app.set(ANDROID+"label", "Phonei")
    app.set(ANDROID+"debuggable", "false")
    app.set(ANDROID+"testOnly", "false")
    tree.write(dest/"manifest-unsigned.xml", encoding="utf-8", xml_declaration=True)

def prepare(repo, commit, out, cache, code, name):
    require(1 <= code <= 2100000000 and re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+",name), "explicit production version required")
    require(cache.is_dir(), "existing verified reader dependency cache required")
    require(not out.exists() and repo not in out.parents and out!=repo, "output must be new and outside source repository")
    data = source_archive(repo, commit)
    out.mkdir(mode=0o700)
    extract_source(data,out)
    project = out/"build-parity"
    project.mkdir()
    for filename in ("settings.gradle","build.gradle","manifest-release.xml","ProductionGateTest.java","verify.py","legacy_unsigned.py","run_agp.py","prepare.py","test_parity.py"):
        shutil.copyfile(HERE/filename, project/filename)
    manifest(out/"AndroidManifest.xml", project, code, name)
    (project/"candidate-version.properties").write_text(f"code={code}\nname={name}\n")
    subprocess.run([sys.executable,str(out/"scripts/ui_catalog.py"),"--check"],cwd=out,check=True)
    env = dict(os.environ, PHONEI_READER_DEPS_CACHE=str(cache.resolve()), PYTHONDONTWRITEBYTECODE="1")
    staging=project/"reader-runtime"
    cp = subprocess.check_output([sys.executable,str(out/"scripts/reader-deps.py"),"prepare",str(staging.resolve())],cwd=out,env=env,text=True)
    # Use the existing production resource extractor after hash verification.
    spec=importlib.util.spec_from_file_location("reader_deps",out/"scripts/reader-deps.py")
    module=importlib.util.module_from_spec(spec)
    sys.dont_write_bytecode=True
    spec.loader.exec_module(module)
    resources=module.java_resources(staging)
    for resource,payload in resources.items():
        target=staging/"resources"/resource
        target.parent.mkdir(parents=True,exist_ok=True)
        target.write_bytes(payload)
    provenance={"format":1, "source_commit":commit,"source_archive_sha256":sha(data),
                "version_code":code,"version_name":name,"gradle_version":"8.13","agp_version":"8.13.2",
                "gradle_distribution_sha256":DIST_SHA,
                "reader_jars":{p.name:sha(p.read_bytes()) for p in sorted((staging/"jars").glob("*.jar"))},
                "reader_resource_count":len(resources),
                "source_files":{str(p.relative_to(out)):sha(p.read_bytes())
                                for p in sorted(out.rglob("*")) if p.is_file() and project not in p.parents},
                "reader_staged":{str(p.relative_to(staging)):sha(p.read_bytes())
                                  for p in sorted(staging.rglob("*")) if p.is_file()},
                "build_inputs":{str(p.relative_to(project)):sha(p.read_bytes()) for p in sorted(project.iterdir()) if p.is_file()},
                "status":"PREPARED_ONLY_UNSIGNED"}
    (project/"candidate-provenance.json").write_text(json.dumps(provenance,sort_keys=True,indent=2)+"\n")
    print("Prepared exact source",commit,"with",len(resources),"verified reader resources; no build or signing.")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo",type=Path,required=True)
    parser.add_argument("--commit",required=True)
    parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--reader-cache",type=Path,required=True)
    parser.add_argument("--version-code",type=int,required=True)
    parser.add_argument("--version-name",required=True)
    a=parser.parse_args()
    try:
        prepare(a.repo.resolve(),a.commit,a.out.resolve(),a.reader_cache.resolve(),a.version_code,a.version_name)
    except (ValueError,OSError,subprocess.CalledProcessError,ET.ParseError) as e:
        sys.exit("parity preparation failed: "+str(e))
