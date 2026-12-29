#!/usr/bin/env python3
"""Audit candidate build-tool metadata against fixed official publisher endpoints; never execute any dependency."""
import collections,concurrent.futures,hashlib,json,re,subprocess,sys,zipfile,xml.etree.ElementTree as E
from pathlib import Path

ARCHIVE_SHA="59d21e6e174c5adc228bd635932bd5b9990dd079eae639ba9c689e5ebcf0c6e0"
METADATA_SHA="472cc3de98d15de60e882c236b3a9341141638ac1c5e5f330fde58e0618bd1fc"
LOCK_SHA="dda5a066a295351bcee77bbcac63c1326cc205f30fe6fe46733976aaede83a90"
GOOGLE="https://dl.google.com/dl/android/maven2/"
CENTRAL="https://repo.maven.apache.org/maven2/"

def sha(data):return hashlib.sha256(data).hexdigest()
def require(v,reason):
    if not v: raise ValueError(reason)
def origin(group):
    return GOOGLE if group=="com.android" or group.startswith(("com.android.","androidx.","com.google.testing.platform")) else CENTRAL
def url(coord,name):
    g,a,v=coord
    require(all(re.fullmatch(r"[A-Za-z0-9_.+\-]+",x) for x in (*coord,name)),"unsafe coordinate")
    return origin(g)+"/".join((g.replace(".","/"),a,v,name))
def get(url):
    # Small metadata or checksum only. No redirect, no credential, no executable.
    p=subprocess.run(["curl","--silent","--show-error","--max-time","12","--max-filesize","250000",
                      "--write-out","\n%{http_code}",url],capture_output=True)
    if p.returncode:return f"unavailable_curl_{p.returncode}",b""
    body,_,status=p.stdout.rpartition(b"\n")
    return status.decode("ascii","replace"),body
def ns_of(root):
    return {"m":root.tag[1:root.tag.index("}")]} if root.tag.startswith("{") else {}
def tags(node,name,ns):
    return node.findall("m:"+name,ns) if ns else node.findall(name)
def child(node,name,ns):
    return node.find("m:"+name,ns) if ns else node.find(name)
def v(node,name,ns):
    n=child(node,name,ns);return "" if n is None or n.text is None else n.text.strip()
def audit(source,out,prior_file):
    prior=json.loads(prior_file.read_text())
    previous={(r["coordinate"],r["file"]):r for r in prior["records"]}
    previous_licenses=prior["declared_licenses"]
    reused=collections.Counter()
    require(sha(source.read_bytes())==ARCHIVE_SHA,"unexpected artifact ZIP")
    with zipfile.ZipFile(source) as z:
        require(set(z.namelist())=={"review-summary.json","agp.pom","agp.module","candidate-gradle.lockfile","candidate-verification-metadata.xml","aapt2.pom","aapt2-linux.sha256"},"unexpected artifact members")
        metadata=z.read("candidate-verification-metadata.xml"); lock=z.read("candidate-gradle.lockfile")
        root_pom=z.read("agp.pom")
        root_module=z.read("agp.module")
        aapt_pom=z.read("aapt2.pom")
        aapt_sha=z.read("aapt2-linux.sha256").decode().strip()
    require(sha(root_pom)=="dee29ade82bed203dd7f111adf611cf5f4748df1bf7d26738bb4ddc6a017770c"
            and sha(root_module)=="db3d5b05c656ec40396effe1293298e2b13104e316c4bcb6a19dbafad8c86d05"
            and sha(aapt_pom)=="969c8502435057e4e55abf0c31de8ae2e915719846e43b0736ce3e8eb6099062"
            and aapt_sha=="fa1014cb1431622d292ef55ba870e75882ea19987bec541698b912f446a2d08f","publisher metadata pinned by resolution workflow changed")
    require(b"org.apache.commons:commons-compress:1.27.1=toolchain" in lock,"safe compress lock missing")
    require(sha(metadata)==METADATA_SHA and sha(lock)==LOCK_SHA,"candidate manifest digest mismatch")
    root=E.fromstring(metadata); ns=ns_of(root)
    config=child(root,"configuration",ns)
    require(v(config,"verify-metadata",ns)=="true" and v(config,"verify-signatures",ns)=="false","unexpected Gradle verification policy")
    require(all(n.tag.split("}")[-1] in ("verify-metadata","verify-signatures") for n in config),"unexpected bypass config")
    records={}
    for comp in tags(child(root,"components",ns),"component",ns):
        coord=tuple(comp.attrib[x] for x in ("group","name","version"))
        for art in tags(comp,"artifact",ns):
            name=art.attrib["name"]; digests=tags(art,"sha256",ns)
            require(len(digests)==1 and re.fullmatch("[0-9a-f]{64}",digests[0].attrib["value"]),"bad candidate SHA")
            key=(coord,name)
            require(key not in records,"duplicate candidate artifact")
            records[key]={"sha256":digests[0].attrib["value"],"origin":origin(coord[0])}
    metadata_keys=[k for k in records if k[1].endswith((".pom",".module"))]
    jars=[k for k in records if k[1].endswith(".jar")]
    require(len(records)==278 and len(jars)==111 and len(metadata_keys)==167,"graph size mismatch")
    def old_exact(key):
        c,n=key
        prior=previous.get((":".join(c),n))
        if prior and prior["sha256"]!=records[key]["sha256"]:
            raise ValueError("Same coordinate changed digest: "+":".join(c)+"/"+n)
        if prior and prior["origin"]==records[key]["origin"]: return prior
        return None
    contents={}
    def check_meta(key):
        coord,name=key
        if key==(("com.android.tools.build","gradle","9.5.3"),"gradle-9.5.3.module"):
            require(sha(root_module)==records[key]["sha256"],"root module candidate mismatch")
            return key,{"result":"exact_official_metadata_bytes","actual_sha256":sha(root_module),"evidence":"official_publisher_pin_already_checked"},root_module
        if key==(("com.android.tools.build","aapt2","9.5.3-16666295"),"aapt2-9.5.3-16666295.pom"):
            require(sha(aapt_pom)==records[key]["sha256"],"aapt2 POM candidate mismatch")
            return key,{"result":"exact_official_metadata_bytes","actual_sha256":sha(aapt_pom),"evidence":"official_publisher_pin_already_checked"},aapt_pom
        old=old_exact(key)
        if old and old["result"]=="exact_official_metadata_bytes":
            return key,{"result":old["result"],"actual_sha256":old["actual_sha256"],"evidence":"reused_prior_exact_official_bytes"},None
        status,body=get(url(coord,name))
        if status!="200": return key,{"result":"metadata_unavailable","http":status},None
        actual=sha(body)
        if actual!=records[key]["sha256"]: return key,{"result":"metadata_mismatch","actual_sha256":actual},None
        return key,{"result":"exact_official_metadata_bytes","actual_sha256":actual},body
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        for i,(key,result,body) in enumerate(pool.map(check_meta,metadata_keys),1):
            records[key].update(result)
            if result.get("evidence","").startswith("reused_"):reused["metadata"]+=1
            if body is not None:contents[key]=body
            if i%30==0:print("metadata checked",i,"/",len(metadata_keys),flush=True)
    module_hash={}
    poms={}
    for (coord,name),body in contents.items():
        if name.endswith(".module"):
            j=json.loads(body)
            for variant in j.get("variants",[]):
                for f in variant.get("files",[]):
                    if f.get("sha256"):module_hash.setdefault((coord,f["name"]),set()).add(f["sha256"])
        elif name.endswith(".pom"):
            poms[coord]=E.fromstring(body)
    # Root official AGP POM was separately pinned and supplied by the workflow.
    poms[("com.android.tools.build","gradle","9.5.3")]=E.fromstring(root_pom)
    def check_jar(key):
        expected=records[key]["sha256"]; found=module_hash.get(key,set())
        if key==(("com.android.tools.build","aapt2","9.5.3-16666295"),"aapt2-9.5.3-16666295-linux.jar"):
            return key,{"result":"publisher_sidecar_sha256" if aapt_sha==expected else "publisher_sidecar_mismatch","publisher_sha256":aapt_sha,"evidence":"official_publisher_pin_already_checked"}
        old=old_exact(key)
        if old and old["result"] in ("publisher_module_sha256","publisher_sidecar_sha256"):
            return key,{"result":old["result"],"publisher_sha256":old["publisher_sha256"],"evidence":"reused_prior_exact_publisher_proof"}
        if old and old["result"]=="sha256_unavailable_TOFU" and old.get("http")=="404":
            return key,{"result":old["result"],"http":"404","evidence":"reused_same_day_publisher_404"}

        if found:
            return key,{"result":"publisher_module_sha256" if found=={expected} else "publisher_module_mismatch","publisher_sha256":sorted(found)}
        coord,name=key; status,body=get(url(coord,name)+".sha256")
        if status=="200":
            token=body.decode("ascii","ignore").strip().split()
            if not token or not re.fullmatch("[0-9a-fA-F]{64}",token[0]):return key,{"result":"invalid_publisher_sha256"}
            actual=token[0].lower()
            return key,{"result":"publisher_sidecar_sha256" if actual==expected else "publisher_sidecar_mismatch","publisher_sha256":actual}
        return key,{"result":"sha256_unavailable_TOFU","http":status}
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        for i,(key,result) in enumerate(pool.map(check_jar,jars),1):
            records[key].update(result)
            if result.get("evidence","").startswith("reused_"):reused["binary"]+=1
            if i%30==0:print("binary hash checked",i,"/",len(jars),flush=True)
    # Resolve declared/inherited Maven license metadata only; do not infer legal
    # rights from group name or execute/download binaries to look for licenses.
    def licenses(coord,seen=()):
        if coord in seen:return []
        if coord not in poms:return previous_licenses.get(":".join(coord),[])
        p=poms[coord];ns=ns_of(p); ls=child(p,"licenses",ns)
        if ls is not None:
            labels=[{"name":v(x,"name",ns),"url":v(x,"url",ns)} for x in tags(ls,"license",ns)]
            if labels:return labels
        parent=child(p,"parent",ns)
        if parent is None:return []
        return licenses(tuple(v(parent,x,ns) for x in ("groupId","artifactId","version")),seen+(coord,))
    jar_licenses={}
    for coord,name in jars:
        jar_licenses[":".join(coord)]=licenses(coord)
    result=collections.Counter(r["result"] for r in records.values())
    labels=collections.Counter(l["name"] for ls in jar_licenses.values() for l in ls)
    summary={"status":"CANDIDATE_ONLY_NOT_TRUST_APPROVAL","results":dict(result),
             "license_names_from_poms":dict(labels),"unknown_license_coordinates":[k for k,x in jar_licenses.items() if not x],
             "reused_same_exact_coordinate_evidence":dict(reused),"binary_components":len(jar_licenses),"known_license_coordinates":sum(bool(x) for x in jar_licenses.values()),
             "all_jars_independently_sha256_matched":all(records[k]["result"] in ("publisher_module_sha256","publisher_sidecar_sha256") for k in jars),
             "all_metadata_bytes_matched":all(records[k]["result"]=="exact_official_metadata_bytes" for k in metadata_keys)}
    out.write_text(json.dumps({"summary":summary,"records":[{"coordinate":":".join(c),"file":n,**r} for (c,n),r in sorted(records.items())],
                              "declared_licenses":jar_licenses},sort_keys=True,indent=2)+"\n")
    print(json.dumps(summary,sort_keys=True,indent=2))
if __name__=="__main__":audit(Path(sys.argv[1]),Path(sys.argv[2]),Path(sys.argv[3]))
