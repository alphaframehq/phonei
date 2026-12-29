#!/usr/bin/env python3
"""Inspect exact strict-resolution cache as inert data. Never execute dependency JARs."""
import collections,hashlib,json,re,sys,zipfile,xml.etree.ElementTree as ET
from pathlib import Path
META_SHA="472cc3de98d15de60e882c236b3a9341141638ac1c5e5f330fde58e0618bd1fc"
LOCK_SHA="dda5a066a295351bcee77bbcac63c1326cc205f30fe6fe46733976aaede83a90"
AGP_POM_SHA="dee29ade82bed203dd7f111adf611cf5f4748df1bf7d26738bb4ddc6a017770c"

def req(v,msg):
    if not v: raise ValueError(msg)
def sha(p):
    with p.open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()
def ns(root):
    return {"m":root.tag[1:root.tag.index("}")]} if root.tag.startswith("{") else {}
def tags(node,name,n):
    return node.findall("m:"+name,n) if n else node.findall(name)
def child(node,name,n):
    return node.find("m:"+name,n) if n else node.find(name)
def val(node,name,n):
    c=child(node,name,n);return "" if c is None or c.text is None else c.text.strip()
def repository(group):
    return "Google Maven" if group=="com.android" or group.startswith(("com.android.","androidx.")) or group=="com.google.testing.platform" else "Maven Central"

def license_tags(text):
    lo=text.lower()
    checks={"Apache-2.0":("apache license","version 2.0"),
            "BSD-style":("redistribution and use","neither the name"),
            "MIT":("permission is hereby granted, free of charge",),
            "MPL":("mozilla public license",),
            "LGPL":("gnu lesser general public license",),
            "GPL":("gnu general public license",),
            "CDDL":("common development and distribution license",),
            "Eclipse":("eclipse public license",),
            "Public-domain":("public domain",)}
    return sorted(k for k,parts in checks.items() if all(p in lo for p in parts))

def jar_notices(path):
    notices=[]; unexamined=0; total=0
    with zipfile.ZipFile(path) as z:
        info=z.infolist()
        req(len(info)<=100000,"archive member count exceeds inspection bound")
        for i in info:
            name=i.filename
            if i.is_dir():continue
            leaf=name.rsplit("/",1)[-1].lower()
            if not re.fullmatch(r"(?:license(?:s)?|notice|copying|dependencies|third[_-]party[_-]licenses|copyright)(?:[._-][a-z0-9_.-]+)?",leaf):continue
            if (len(name)>240 or not re.fullmatch(r"[A-Za-z0-9_./+\-]+",name)
                    or ".." in name.split("/") or i.file_size>262144 or len(notices)>=48
                    or total+i.file_size>1048576):
                unexamined+=1;continue
            with z.open(i) as f:data=f.read(262145)
            req(len(data)==i.file_size and len(data)<=262144,"license metadata size mismatch")
            total+=len(data)
            notices.append({"name":name,"bytes":len(data),"sha256":hashlib.sha256(data).hexdigest(),
                            "text_license_indicators":license_tags(data.decode("utf-8","replace"))})
    return notices,unexamined

def locked_coordinates(lock):
    selected=set()
    for line in lock.read_text().splitlines():
        if not line or line.startswith("#") or line.startswith("empty="):continue
        key,sep,configuration=line.partition("=")
        coordinate=tuple(key.split(":"))
        req(sep and configuration=="toolchain" and len(coordinate)==3,"unexpected lock entry")
        selected.add(coordinate)
    req(selected,"selected lock graph empty")
    return selected

def initial_unselected_metadata(coordinate,file,selected):
    # Initial discovery can retrieve POMs/module metadata for versions later
    # evicted by locking. Absence is explicit evidence, not a verified match.
    # Never allow missing selected coordinates or any missing binary.
    return coordinate not in selected and file.endswith((".pom",".module"))

def main():
    evidence=Path(sys.argv[1]); cache=Path(sys.argv[2]); output=Path(sys.argv[3])
    meta=evidence/"CANDIDATE-verification-metadata.xml"; lock=evidence/"CANDIDATE-gradle.lockfile"
    req(sha(meta)==META_SHA and sha(lock)==LOCK_SHA,"candidate pin changed")
    root=ET.parse(meta).getroot();n=ns(root)
    c=child(root,"configuration",n)
    req(val(c,"verify-metadata",n)=="true" and val(c,"verify-signatures",n)=="false","unexpected verifier profile")
    req(all(i.tag.split("}")[-1] in ("verify-metadata","verify-signatures") for i in c),"unknown verification exception")
    selected=locked_coordinates(lock)
    seen={}; expected=set(); absent_unselected=[]; all_keys=set()
    for node in tags(child(root,"components",n),"component",n):
        coordinate=tuple(node.attrib[k] for k in ("group","name","version"))
        req(all(re.fullmatch(r"[A-Za-z0-9_.+\-]+",part) for part in coordinate),"unsafe dependency coordinate")
        for a in tags(node,"artifact",n):
            file=a.attrib["name"]
            req(re.fullmatch(r"[A-Za-z0-9_.+\-]+",file),"unsafe artifact name")
            hs=tags(a,"sha256",n);req(len(hs)==1 and re.fullmatch("[0-9a-f]{64}",hs[0].attrib.get("value","")),"missing/ambiguous checksum")
            key=(*coordinate,file);req(key not in all_keys,"duplicate artifact");all_keys.add(key)
            exact=list(cache.joinpath(*coordinate).glob("*/"+file))
            if not exact and initial_unselected_metadata(coordinate,file,selected):
                absent_unselected.append({"coordinate":":".join(coordinate),"file":file,
                    "initial_candidate_sha256":hs[0].attrib["value"],"status":"INITIAL_UNSELECTED_METADATA_NOT_FETCHED"})
                continue
            req(len(exact)==1 and exact[0].is_file() and not exact[0].is_symlink(),"locked artifact missing/ambiguous: "+":".join(key))
            req(not file.endswith(".jar") or coordinate in selected,"unexpected unselected binary")
            path=exact[0]; digest=sha(path)
            req(digest==hs[0].attrib["value"],"artifact hash mismatch: "+":".join(key))
            expected.add(path.resolve())
            seen[key]={"coordinate":":".join(coordinate),"file":file,"sha256":digest,
                       "bytes":path.stat().st_size,"origin":repository(coordinate[0]),"path":path,
                       "selected_coordinate":coordinate in selected}
    req(len(all_keys)==278 and len(seen)+len(absent_unselected)==278,"candidate metadata graph incomplete")
    req(selected<={k[:3] for k in seen},"selected coordinate missing from actual cache evidence")
    actual={p.resolve() for p in cache.glob("*/*/*/*/*") if p.is_file()}
    req(actual==expected,"unexpected or missing cache artifact outside exact candidate metadata")
    poms={}
    for k,row in seen.items():
        if k[-1].endswith(".pom"):poms[k[:3]]=ET.parse(row["path"]).getroot()
    # Root AGP POM was already separately publisher-pinned (Gradle selects
    # .module instead). Include its license metadata as supplementary evidence.
    root_pom=evidence/"official-agp.pom"
    req(sha(root_pom)==AGP_POM_SHA,"supplemental official AGP POM changed")
    poms[("com.android.tools.build","gradle","9.5.3")]=ET.parse(root_pom).getroot()
    def declared(coord,visited=()):
        if coord in visited or coord not in poms:return []
        p=poms[coord];base=ns(p); node=child(p,"licenses",base)
        if node is not None:
            labels=[{"name":val(x,"name",base),"url":val(x,"url",base)} for x in tags(node,"license",base)]
            if labels:return labels
        parent=child(p,"parent",base)
        return [] if parent is None else declared(tuple(val(parent,k,base) for k in ("groupId","artifactId","version")),visited+(coord,))
    jars=[]
    for key,row in seen.items():
        path=row.pop("path")
        if key[-1].endswith(".jar"):
            notices,unexamined=jar_notices(path)
            row.update({"declared_pom_licenses":declared(key[:3]),"packaged_license_notice_indicators":notices,
                        "notice_files_not_examined_due_to_limits":unexamined,"disposition":"OFFICIAL_BYTES_RECHECKED_NOT_EXECUTION_APPROVAL"})
            jars.append(row)
    req(len(jars)==111,"unexpected binary count")
    missing=[r["coordinate"] for r in jars if not r["declared_pom_licenses"] and not any(n["text_license_indicators"] for n in r["packaged_license_notice_indicators"])]
    summary={"status":"INDEPENDENT_OFFICIAL_BYTES_RECHECK_NOT_EXECUTION_APPROVAL",
             "artifact_and_metadata_hash_matches":len(seen),"binary_hash_matches":len(jars),
             "metadata_hash_matches":len(seen)-len(jars),
             "initial_unselected_metadata_not_fetched":len(absent_unselected),
             "origins":dict(collections.Counter(r["origin"] for r in seen.values())),
             "binary_artifacts_with_pom_license_declaration":sum(bool(r["declared_pom_licenses"]) for r in jars),
             "binary_artifacts_with_packaged_license_notice":sum(bool(r["packaged_license_notice_indicators"]) for r in jars),
             "binary_artifacts_without_resolved_license_indicators":sorted(set(missing)),
             "bounded_unexamined_notice_files":sum(r["notice_files_not_examined_due_to_limits"] for r in jars),
             "candidate_graph_sha256":LOCK_SHA,"candidate_verification_sha256":META_SHA}
    output.mkdir(exist_ok=True)
    (output/"provenance-summary.json").write_text(json.dumps(summary,sort_keys=True,indent=2)+"\n")
    (output/"artifact-hash-license-evidence.json").write_text(json.dumps({"summary":summary,"artifacts":list(seen.values()),"initial_unselected_metadata_not_fetched":absent_unselected},sort_keys=True,indent=2)+"\n")
    print(json.dumps(summary,sort_keys=True))
if __name__=="__main__":main()
