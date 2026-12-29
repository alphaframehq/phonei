#!/usr/bin/env python3
"""Independent old-toolchain unsigned production shape comparator. Never signs or installs."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile

import verify

def digest(path):
    with path.open("rb") as f: return hashlib.file_digest(f,"sha256").hexdigest()
def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--project",type=Path,required=True)
    p.add_argument("--sdk",type=Path,required=True)
    p.add_argument("--java-home",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True)
    a=p.parse_args()
    project,sdk,jdk,out=(x.resolve() for x in (a.project,a.sdk,a.java_home,a.out))
    require=verify.require
    require(not out.exists() and out!=project.parent and project.parent not in out.parents,
            "output directory must be new and outside prepared source")
    tools=sdk/"build-tools/36.0.0"; android=sdk/"platforms/android-36/android.jar"
    require("Pkg.Revision=36.0.0" in (tools/"source.properties").read_text().splitlines(),"wrong SDK Build Tools")
    require("AndroidVersion.ApiLevel=36" in (android.parent/"source.properties").read_text().splitlines(),"wrong SDK platform")
    java=jdk/"bin/java"; env=dict(os.environ,JAVA_HOME=str(jdk),LC_ALL="C",TZ="UTC")
    for key in ("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS"): env.pop(key,None)
    def run(*args):
        subprocess.run([str(x) for x in args],cwd=project.parent,env=env,check=True)
    out.mkdir(mode=0o700)
    stage=project/"reader-runtime"
    prov=verify.verify_prepared(project)
    for jar in sorted((stage/"jars").glob("*.jar")):
        require(prov["reader_jars"].get(jar.name)==digest(jar),"reader JAR changed")
    # Recheck original JAR pins and regenerate staging, rather than trusting
    # previously prepared class files after any modifications.
    env["PHONEI_READER_DEPS_CACHE"]=str(stage/"jars")
    with tempfile.TemporaryDirectory(prefix="legacy-unsigned-",dir=out) as tmp:
        temp=Path(tmp)
        deps=temp/"reader-deps"
        run(sys.executable,project.parent/"scripts/reader-deps.py","prepare",deps)
        jars=sorted((deps/"jars").glob("*.jar"))
        cp=os.pathsep.join(map(str,jars))
        classes=temp/"classes"; classes.mkdir()
        sources=sorted((project.parent/"src/com/phonei/app").glob("*.java"))
        require(sources,"source list empty")
        run(java,"-m","jdk.compiler/com.sun.tools.javac.Main","-source","8","-target","8",
            "-encoding","UTF-8","-proc:none","-cp",str(android)+os.pathsep+cp,
            "-d",classes,*sources)
        # Compile/run the actual package/debug predicate before D8. Test class
        # must never enter the app DEX.
        checks=temp/"checks"; checks.mkdir()
        run(java,"-m","jdk.compiler/com.sun.tools.javac.Main","-encoding","UTF-8",
            "-proc:none","-cp",str(classes)+os.pathsep+cp,"-d",checks,project/"ProductionGateTest.java")
        run(java,"-cp",str(checks)+os.pathsep+str(classes)+os.pathsep+cp,"com.phonei.app.ProductionGateTest")
        dex=temp/"dex"; dex.mkdir()
        run(tools/"d8","--release","--min-api","26","--lib",android,"--output",dex,
            *sorted(classes.rglob("*.class")),*sorted((deps/"classes").glob("*.jar")))
        compiled=temp/"res.zip"
        run(tools/"aapt2","compile","--dir",project.parent/"res","-o",compiled)
        results={}
        for variant,package in verify.IDS.items():
            unaligned=temp/(variant+".apk")
            run(tools/"aapt2","link","-I",android,"--manifest",project/"manifest-unsigned.xml",
                "--rename-manifest-package",package,"-A",project.parent/"assets","-o",unaligned,compiled)
            run(sys.executable,project.parent/"scripts/reader-deps.py","package",deps,dex,unaligned)
            candidate=out/(variant+"-unsigned.apk")
            run(tools/"zipalign","-f","4",unaligned,candidate)
            results[variant]=verify.verify_one(sdk,project,candidate,variant,prov["version_code"],prov["version_name"])
        run(sys.executable,project.parent/"tests/reader/verify_reader_packaging.py",
            "--apk",out/"play-unsigned.apk","--apk",out/"direct-unsigned.apk","--deps",deps/"jars")
        tool_files=[android,java,jdk/"lib/modules",jdk/"release",tools/"source.properties",
                    *(tools/x for x in ("aapt","aapt2","d8","zipalign","apksigner")),
                    *sorted((tools/"lib").glob("*.jar"))]
        # Fingerprints, not a claim of independently signed SDK/toolchain provenance.
        prov["toolchain"]={x.name:digest(x) for x in tool_files}
        prov["artifacts"]=results
        prov["status"]="VERIFIED_UNSIGNED_LEGACY_COMPARATOR_NOT_RELEASE"
        (out/"provenance.json").write_text(json.dumps(prov,sort_keys=True,indent=2)+"\n")
        print(json.dumps(results,sort_keys=True,indent=2))
if __name__=="__main__":
    try: main()
    except (ValueError,OSError,subprocess.CalledProcessError) as exc:
        sys.exit("unsigned comparator failed: "+str(exc))
