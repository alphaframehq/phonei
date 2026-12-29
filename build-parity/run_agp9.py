#!/usr/bin/env python3
"""AGP 9.5.3 unsigned Java parity pilot, network-disabled and separately review-gated."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

import verify
DIST_SHA="9c0f7faeeb306cb14e4279a3e084ca6b596894089a0638e68a07c945a32c9e14"
AGP_SHA="1fe359f8e9cd9dcd8d54c4f6547e43a24cf3a968064e34755a472c4eb410adcd"
AAPT2_SHA="fa1014cb1431622d292ef55ba870e75882ea19987bec541698b912f446a2d08f"
CANDIDATE_METADATA_SHA="472cc3de98d15de60e882c236b3a9341141638ac1c5e5f330fde58e0618bd1fc"
CANDIDATE_LOCK_SHA="dda5a066a295351bcee77bbcac63c1326cc205f30fe6fe46733976aaede83a90"

def checked(path,digest,what):
    verify.require(re.fullmatch("[0-9a-f]{64}",digest) and verify.sha(path)==digest,what+" digest mismatch")
def validate_metadata(path):
    root=ET.parse(path).getroot()
    ns={"v":root.tag[1:root.tag.index("}")]} if root.tag.startswith("{") else {}
    def find(n,name): return n.find("v:"+name,ns) if ns else n.find(name)
    def all_(n,name): return n.findall("v:"+name,ns) if ns else n.findall(name)
    config=find(root,"configuration")
    verify.require(config is not None and find(config,"verify-metadata") is not None
                   and find(config,"verify-metadata").text=="true","dependency metadata must be verified")
    for key in ("trusted-artifacts","ignored-keys"):
        node=find(config,key)
        verify.require(node is None or not list(node),"verification bypass entries forbidden")
    comps=find(root,"components")
    verify.require(comps is not None and list(comps),"no resolved dependency graph")
    agp=False; aapt2=False
    for component in all_(comps,"component"):
        artifacts=all_(component,"artifact")
        verify.require(artifacts,"unverified component")
        for artifact in artifacts:
            hashes=all_(artifact,"sha256")
            verify.require(len(hashes)==1 and re.fullmatch("[0-9a-f]{64}",hashes[0].attrib.get("value",""))
                           and not list(hashes[0]),"artifact must have exactly one reviewed SHA-256")
            if (component.attrib.get("group"),component.attrib.get("name"),component.attrib.get("version"),artifact.attrib.get("name"))==(
                    "com.android.tools.build","gradle","9.5.3","gradle-9.5.3.jar"):
                verify.require(hashes[0].attrib["value"]==AGP_SHA,"AGP publisher digest mismatch")
                agp=True
            if (component.attrib.get("group"),component.attrib.get("name"),component.attrib.get("version"),artifact.attrib.get("name"))==(
                    "com.android.tools.build","aapt2","9.5.3-16666295","aapt2-9.5.3-16666295-linux.jar"):
                verify.require(hashes[0].attrib["value"]==AAPT2_SHA,"AAPT2 publisher digest mismatch")
                aapt2=True
    verify.require(agp and aapt2,"reviewed AGP and AAPT2 exact JAR pins required")
def validate_review(record,source,verification_sha,graph_sha):
    require=verify.require
    require(record.get("status")=="reviewed_for_unsigned_isolated_java_parity"
            and record.get("source_commit")==source
            and record.get("agp_version")=="9.5.3" and record.get("gradle_version")=="9.6.1"
            and record.get("verification_sha256")==verification_sha==CANDIDATE_METADATA_SHA
            and record.get("graph_sha256")==graph_sha==CANDIDATE_LOCK_SHA,
            "candidate evidence is not an independently reviewed exact pilot approval")
    for key in ("all_binary_independent_official_bytes_or_publisher_verified",
                "all_metadata_verified","license_review_complete",
                "build_tool_cve_exposure_review_complete",
                "trusted_source_only_no_external_inputs_no_jwt",
                "dedicated_disposable_workspace_no_credentials_or_user_data"):
        require(record.get(key) is True,"review incomplete: "+key)
    require(record.get("jose4j_cve_2024_29371_decision")=="isolated_trusted_source_unsigned_apk_only"
            and record.get("production_signing_approved") is False,
            "explicit confined CVE decision required; not production approved")

def validate_lock(text):
    verify.require("com.android.tools.build:gradle:9.5.3=" in text
                   and "com.android.tools.build:aapt2:9.5.3-16666295=" in text,
                   "AGP/AAPT2 missing from dependency lock")
    verify.require("org.apache.commons:commons-compress:1.27.1=toolchain" in text
                   and "org.bitbucket.b_c:jose4j:0.9.5=toolchain" in text,
                   "unexpected selected toolchain security dependencies; stop for a new review")

def namespace_prefix():
    unshare=shutil.which("unshare"); ip=shutil.which("ip"); bash=shutil.which("bash")
    verify.require(unshare and ip and bash,"network isolation prerequisites unavailable")
    # Virtual root in a NEW Linux user/network namespace only; no host root,
    # sudo, host-network changes or fallback to an online build.
    prefix=[unshare,"--user","--map-root-user","--net","--",bash,"-c",
            'set -euo pipefail; "$1" link set lo up; shift; exec "$@"',"phonei-isolated",ip]
    return prefix

def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("project","sdk","java-home","gradle-zip","modules-cache","verification-metadata","graph-lock","review-record"):
        p.add_argument("--"+name,type=Path,required=True)
    p.add_argument("--verification-sha256",required=True)
    p.add_argument("--graph-sha256",required=True)
    p.add_argument("--review-sha256",required=True)
    a=p.parse_args()
    project=a.project.resolve()
    provenance=verify.verify_prepared(project)
    verify.require(provenance.get("agp_version")=="9.5.3" and provenance.get("gradle_version")=="9.6.1"
                   and provenance.get("gradle_distribution_sha256")==DIST_SHA,
                   "prepared project must use exact AGP9 profile")
    verify.require(a.verification_sha256==CANDIDATE_METADATA_SHA and a.graph_sha256==CANDIDATE_LOCK_SHA,
                   "graph differs from exact resolution candidate; review a new profile")
    checked(a.gradle_zip,DIST_SHA,"official Gradle ZIP")
    checked(a.verification_metadata,a.verification_sha256,"reviewed verification metadata")
    checked(a.graph_lock,a.graph_sha256,"reviewed toolchain dependency lock")
    validate_metadata(a.verification_metadata)
    validate_lock(a.graph_lock.read_text())
    checked(a.review_record,a.review_sha256,"independent review record")
    validate_review(json.loads(a.review_record.read_text()),provenance["source_commit"],a.verification_sha256,a.graph_sha256)
    prefix=namespace_prefix()
    # Fail closed before unpacking tools/cache or any plugin execution.
    subprocess.run([*prefix,"/usr/bin/true"],check=True,env={"PATH":"/usr/bin:/bin:/usr/sbin:/sbin"})
    verify.require(a.modules_cache.is_dir() and a.modules_cache.name=="modules-2" and not a.modules_cache.is_symlink(),
                   "dedicated Gradle modules-2 cache required")
    verify.require(all(not p.is_symlink() and (p.is_file() or p.is_dir()) for p in a.modules_cache.rglob("*")),
                   "links or special files forbidden in dependency cache")
    verify.require(not (project/"gradle").exists(),"project already has Gradle verification config")
    # Work in an isolated Gradle home: no inherited init scripts or credentials.
    with tempfile.TemporaryDirectory(prefix="phonei-gradle-offline-") as directory:
        temp=Path(directory); home=temp/"home"; home.mkdir()
        shutil.copytree(a.modules_cache,home/"caches/modules-2",ignore=shutil.ignore_patterns("*.lock","*.lck"))
        subprocess.run(["unzip","-q",str(a.gradle_zip.resolve()),"-d",str(temp)],check=True)
        (project/"gradle").mkdir()
        shutil.copyfile(a.verification_metadata,project/"gradle/verification-metadata.xml")
        gradle=temp/"gradle-9.6.1/bin/gradle"
        disposable_home=temp/"disposable-home";disposable_home.mkdir()
        scratch=temp/"scratch";scratch.mkdir()
        # Do not inherit user HOME, auth tokens, proxy settings or Java/Gradle
        # initialization options. Run only on a separately reviewed dedicated
        # disposable host: a network namespace is not filesystem isolation.
        env={"GRADLE_USER_HOME":str(home),"JAVA_HOME":str(a.java_home.resolve()),
             "ANDROID_HOME":str(a.sdk.resolve()),"ANDROID_SDK_ROOT":str(a.sdk.resolve()),
             "HOME":str(disposable_home),"XDG_CONFIG_HOME":str(disposable_home/"config"),
             "XDG_CACHE_HOME":str(disposable_home/"cache"),"TMPDIR":str(scratch),
             "PATH":str(a.java_home.resolve()/"bin")+":/usr/bin:/bin:/usr/sbin:/sbin",
             "TZ":"UTC","LC_ALL":"C.UTF-8"}
        subprocess.run([*prefix,str(gradle),"-p",str(project),"--offline","--no-daemon","--no-scan",
                        "--console","plain","--max-workers","2","--dependency-verification","strict",
                        "assemblePlayRelease","assembleDirectRelease"],env=env,check=True)
        outputs={}
        for flavor in ("play","direct"):
            candidates=list((project/"build/outputs/apk"/flavor/"release").glob("*.apk"))
            verify.require(len(candidates)==1,"expected one unsigned release shape APK per flavor")
            outputs[flavor]=candidates[0]
        subprocess.run([sys.executable,str(project/"verify.py"),"--sdk",str(a.sdk),"--project",str(project),
                        "--play",str(outputs["play"]),"--direct",str(outputs["direct"])],check=True)
        # Exercise the provider predicate from the compiled production Java classes.
        candidates=list((project/"build/intermediates/javac").rglob("com/phonei/app/DevProviderClient.class"))
        production=[p for p in candidates if "playRelease" in p.parts]
        verify.require(len(production)==1,"compiled production class missing/ambiguous")
        classes=production[0].parents[3]
        checks=temp/"checks"; checks.mkdir()
        jars=os.pathsep.join(str(p) for p in sorted((project/"reader-runtime/jars").glob("*.jar")))
        cp=str(classes)+os.pathsep+jars
        java=a.java_home/"bin/java"
        subprocess.run([*prefix,str(java),"-m","jdk.compiler/com.sun.tools.javac.Main","-proc:none",
                        "-encoding","UTF-8","-cp",cp,"-d",str(checks),str(project/"ProductionGateTest.java")],check=True,env=env)
        subprocess.run([*prefix,str(java),"-cp",str(checks)+os.pathsep+cp,"com.phonei.app.ProductionGateTest"],check=True,env=env)
        evidence={"status":"VERIFIED_UNSIGNED_ISOLATED_AGP9_PILOT_NOT_RELEASE",
                  "source_commit":provenance["source_commit"],"verification_sha256":a.verification_sha256,
                  "graph_sha256":a.graph_sha256,"review_sha256":a.review_sha256,"gradle_zip_sha256":DIST_SHA,
                  "artifacts":{v:{"sha256":verify.sha(path),"bytes":path.stat().st_size} for v,path in outputs.items()}}
        (project/"agp-parity-result.json").write_text(json.dumps(evidence,indent=2,sort_keys=True)+"\n")
        print("AGP unsigned artifact and production predicate verification passed. No install, signing or release.")
if __name__=="__main__":
    try: main()
    except (ValueError,OSError,subprocess.CalledProcessError,ET.ParseError) as e:
        sys.exit("AGP parity blocked: "+str(e))
