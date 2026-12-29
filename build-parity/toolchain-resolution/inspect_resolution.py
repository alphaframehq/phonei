#!/usr/bin/env python3
"""Check initial publisher AGP digest and write a bounded public resolution summary."""
import hashlib,json,re,sys,xml.etree.ElementTree as E
from pathlib import Path

AGP_SHA="e494f7ce75ca6c1abff301d4a70b18fdd3d6af855875f4f85082bb7608f041de"
AGP_POM_SHA="fc7edba93c5b91ce7267fa7bfdc1fa49422efc633ac279a363e02eb0fd29bcad"
AGP_MODULE_SHA="0aac0bee1a4fc65cd69a6788548a7e21d246250c858017e11e3bf23163cb75a7"
AAPT2_SHA="839609d6d776d6dd60a02aa577d97193ce3e650cf1deaabf062321e23bbd6bf6"
AAPT2_POM_SHA="7e085634f503d42a4f3ea14488c25d4a573914db23c64a5a05a0c5c186c93112"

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
            if (comp.attrib["group"],comp.attrib["name"],comp.attrib["version"],art.attrib["name"])==("com.android.tools.build","gradle","8.13.2","gradle-8.13.2.jar"):
                matches.append(hashes[0].attrib["value"])
            if (comp.attrib["group"],comp.attrib["name"],comp.attrib["version"],art.attrib["name"])==("com.android.tools.build","aapt2","8.13.2-14304508","aapt2-8.13.2-14304508-linux.jar"):
                aapt2.append(hashes[0].attrib["value"])
    require(matches==[AGP_SHA],"AGP JAR digest does not match publisher module metadata")
    require(aapt2==[AAPT2_SHA],"AAPT2 Linux JAR digest does not match publisher sidecar")
    require(sha(output/"aapt2.pom")==AAPT2_POM_SHA and (output/"aapt2-linux.sha256").read_text().strip()==AAPT2_SHA,"publisher AAPT2 metadata changed")
    require("com.android.tools.build:gradle:8.13.2=" in lock.read_text(),"AGP graph not locked")
    require(sha(output/"agp.pom")==AGP_POM_SHA and sha(output/"agp.module")==AGP_MODULE_SHA,"publisher metadata changed")
    summary={"status":"CANDIDATE_ONLY_NOT_TRUST_APPROVAL","components":len(items),"artifacts":count,
             "agp_jar_sha256":AGP_SHA,"aapt2_linux_jar_sha256":AAPT2_SHA,"official_pom_sha256":AGP_POM_SHA,"official_module_sha256":AGP_MODULE_SHA,
             "candidate_verification_sha256":sha(xml),"candidate_lock_sha256":sha(lock),
             "gradle_distribution_sha256":"20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78"}
    (output/"review-summary.json").write_text(json.dumps(summary,sort_keys=True,indent=2)+"\n")
    print(json.dumps(summary,sort_keys=True))

if __name__=="__main__":main()
