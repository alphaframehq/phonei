#!/usr/bin/env python3
"""Offline-only AGP parity build. Requires independently reviewed dependency graph/pins."""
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
from prepare import DIST_SHA
AGP_SHA="e494f7ce75ca6c1abff301d4a70b18fdd3d6af855875f4f85082bb7608f041de"
AAPT2_SHA="839609d6d776d6dd60a02aa577d97193ce3e650cf1deaabf062321e23bbd6bf6"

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
                    "com.android.tools.build","gradle","8.13.2","gradle-8.13.2.jar"):
                verify.require(hashes[0].attrib["value"]==AGP_SHA,"AGP publisher digest mismatch")
                agp=True
            if (component.attrib.get("group"),component.attrib.get("name"),component.attrib.get("version"),artifact.attrib.get("name"))==(
                    "com.android.tools.build","aapt2","8.13.2-14304508","aapt2-8.13.2-14304508-linux.jar"):
                verify.require(hashes[0].attrib["value"]==AAPT2_SHA,"AAPT2 publisher digest mismatch")
                aapt2=True
    verify.require(agp and aapt2,"reviewed AGP and AAPT2 exact JAR pins required")
def validate_review(record,verification_sha,graph_sha):
    require=verify.require
    require(record.get("status")=="reviewed_for_isolated_parity"
            and record.get("verification_sha256")==verification_sha
            and record.get("graph_sha256")==graph_sha,
            "candidate evidence is not an independently reviewed approval")
    for key in ("all_binary_publisher_or_signature_verified","all_metadata_verified",
                "license_review_complete","build_tool_vulnerability_review_complete"):
        require(record.get(key) is True,"review incomplete: "+key)

def validate_lock(text):
    verify.require("com.android.tools.build:gradle:8.13.2=" in text
                   and "com.android.tools.build:aapt2:8.13.2-14304508=" in text,
                   "AGP/AAPT2 missing from dependency lock")
    selected=re.findall(r"^org\.apache\.commons:commons-compress:([0-9]+\.[0-9]+\.[0-9]+)=toolchain$",text,re.M)
    verify.require(len(selected)==1 and tuple(map(int,selected[0].split("."))) >= (1,26,0),
                   "Commons Compress absent or below known security fixes; do not execute this graph")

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
    checked(a.gradle_zip,DIST_SHA,"official Gradle ZIP")
    checked(a.verification_metadata,a.verification_sha256,"reviewed verification metadata")
    checked(a.graph_lock,a.graph_sha256,"reviewed toolchain dependency lock")
    validate_metadata(a.verification_metadata)
    validate_lock(a.graph_lock.read_text())
    checked(a.review_record,a.review_sha256,"independent review record")
    validate_review(json.loads(a.review_record.read_text()),a.verification_sha256,a.graph_sha256)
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
        gradle=temp/"gradle-8.13/bin/gradle"
        env=dict(os.environ,GRADLE_USER_HOME=str(home),JAVA_HOME=str(a.java_home.resolve()),
                 ANDROID_HOME=str(a.sdk.resolve()),ANDROID_SDK_ROOT=str(a.sdk.resolve()),TZ="UTC",LC_ALL="C")
        for key in ("GRADLE_OPTS","JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS"):
            env.pop(key,None)
        subprocess.run([str(gradle),"-p",str(project),"--offline","--no-daemon","--no-scan",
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
        subprocess.run([str(java),"-m","jdk.compiler/com.sun.tools.javac.Main","-proc:none",
                        "-encoding","UTF-8","-cp",cp,"-d",str(checks),str(project/"ProductionGateTest.java")],check=True,env=env)
        subprocess.run([str(java),"-cp",str(checks)+os.pathsep+cp,"com.phonei.app.ProductionGateTest"],check=True,env=env)
        evidence={"status":"VERIFIED_UNSIGNED_AGP_CANDIDATE_NOT_RELEASE",
                  "source_commit":provenance["source_commit"],"verification_sha256":a.verification_sha256,
                  "graph_sha256":a.graph_sha256,"review_sha256":a.review_sha256,"gradle_zip_sha256":DIST_SHA,
                  "artifacts":{v:{"sha256":verify.sha(path),"bytes":path.stat().st_size} for v,path in outputs.items()}}
        (project/"agp-parity-result.json").write_text(json.dumps(evidence,indent=2,sort_keys=True)+"\n")
        print("AGP unsigned artifact and production predicate verification passed. No install, signing or release.")
if __name__=="__main__":
    try: main()
    except (ValueError,OSError,subprocess.CalledProcessError,ET.ParseError) as e:
        sys.exit("AGP parity blocked: "+str(e))
