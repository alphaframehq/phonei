#!/usr/bin/env python3
"""Check initial publisher AGP digest and write a bounded public resolution summary."""
import hashlib,json,re,sys,xml.etree.ElementTree as E
from pathlib import Path

AGP_SHA="1fe359f8e9cd9dcd8d54c4f6547e43a24cf3a968064e34755a472c4eb410adcd"
AGP_POM_SHA="dee29ade82bed203dd7f111adf611cf5f4748df1bf7d26738bb4ddc6a017770c"
AGP_MODULE_SHA="db3d5b05c656ec40396effe1293298e2b13104e316c4bcb6a19dbafad8c86d05"
AAPT2_SHA="fa1014cb1431622d292ef55ba870e75882ea19987bec541698b912f446a2d08f"
AAPT2_POM_SHA="969c8502435057e4e55abf0c31de8ae2e915719846e43b0736ce3e8eb6099062"

def require(x,msg):
    if not x: raise ValueError(msg)
def sha(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()

def main():
    root=Path(sys.argv[1]); output=Path(sys.argv[2])
    xml=root/"gradle/verification-metadata.xml"; lock=root/"gradle.lockfile"
    require(xml.stat().st_size<2_000_000 and lock.stat().st_size<500_000,"evidence exceeds bound")
    tree=E.parse(xml).getroot()
    ns={"x":tree.tag[1:tree.tag.index("}")]} if tree.tag.startswith("{") else {}
    def all_(node,tag): return node.findall("x:"+tag,ns) if ns else node.findall(tag)
    components=all_(tree,"components")
    require(len(components)==1,"missing resolved component metadata")
    items=all_(components[0],"component")
    require(items,"empty candidate graph")
    matches=[]; aapt2=[]
    count=0
    for comp in items:
        for key in ("group","name","version"):
            require(re.fullmatch(r"[A-Za-z0-9_.+\-]+",comp.attrib.get(key,"")) is not None,"invalid coordinate")
        files=all_(comp,"artifact"); require(files,"missing artifacts")
        for art in files:
            count+=1
            require(re.fullmatch(r"[A-Za-z0-9_.+\-]+",art.attrib.get("name","")) is not None,"invalid artifact filename")
            hashes=all_(art,"sha256")
            require(len(hashes)==1 and re.fullmatch("[0-9a-f]{64}",hashes[0].attrib.get("value","")),"unresolved or ambiguous hash")
            if (comp.attrib["group"],comp.attrib["name"],comp.attrib["version"],art.attrib["name"])==("com.android.tools.build","gradle","9.5.3","gradle-9.5.3.jar"):
                matches.append(hashes[0].attrib["value"])
            if (comp.attrib["group"],comp.attrib["name"],comp.attrib["version"],art.attrib["name"])==("com.android.tools.build","aapt2","9.5.3-16666295","aapt2-9.5.3-16666295-linux.jar"):
                aapt2.append(hashes[0].attrib["value"])
    require(matches==[AGP_SHA],"AGP JAR digest does not match publisher module metadata")
    require(aapt2==[AAPT2_SHA],"AAPT2 Linux JAR digest does not match publisher sidecar")
    require(sha(output/"aapt2.pom")==AAPT2_POM_SHA and (output/"aapt2-linux.sha256").read_text().strip()==AAPT2_SHA,"publisher AAPT2 metadata changed")
    locked=lock.read_text()
    require("com.android.tools.build:gradle:9.5.3=" in locked,"AGP graph not locked")
    compress=re.findall(r"^org\.apache\.commons:commons-compress:([0-9]+\.[0-9]+\.[0-9]+)=toolchain$",locked,re.M)
    require(len(compress)==1 and tuple(map(int,compress[0].split("."))) >= (1,26,0),
            "Commons Compress selection is absent or below known 1.26.0 security fixes")
    require(sha(output/"agp.pom")==AGP_POM_SHA and sha(output/"agp.module")==AGP_MODULE_SHA,"publisher metadata changed")
    summary={"status":"CANDIDATE_ONLY_NOT_TRUST_APPROVAL","components":len(items),"artifacts":count,"agp_version":"9.5.3","gradle_version":"9.6.1","commons_compress_selected":compress[0],
             "agp_jar_sha256":AGP_SHA,"aapt2_linux_jar_sha256":AAPT2_SHA,"official_pom_sha256":AGP_POM_SHA,"official_module_sha256":AGP_MODULE_SHA,
             "candidate_verification_sha256":sha(xml),"candidate_lock_sha256":sha(lock),
             "gradle_distribution_sha256":"9c0f7faeeb306cb14e4279a3e084ca6b596894089a0638e68a07c945a32c9e14"}
    (output/"review-summary.json").write_text(json.dumps(summary,sort_keys=True,indent=2)+"\n")
    print(json.dumps(summary,sort_keys=True))

if __name__=="__main__":main()
