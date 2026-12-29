#!/usr/bin/env python3
"""Verify two non-debug, unsigned candidate APKs without installation or signing."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import zipfile

IDS={"play":"com.phonei.app","direct":"com.phonei.app.direct"}
PERMISSIONS={"com.android.alarm.permission.SET_ALARM",
             *("android.permission."+x for x in ("RECORD_AUDIO","FOREGROUND_SERVICE",
                "FOREGROUND_SERVICE_MICROPHONE","INTERNET","POST_NOTIFICATIONS"))}
PREFIX="com.phonei.app."
VOICE="android.permission.BIND_VOICE_INTERACTION"
COMPONENTS={
    ("activity",PREFIX+"MainActivity"):(True,None),
    ("receiver",PREFIX+"RoutineReminderReceiver"):(False,None),
    ("receiver",PREFIX+"AppUpdateReceiver"):(False,None),
    ("service",PREFIX+"PhoneiVoiceService"):(True,VOICE),
    ("service",PREFIX+"PhoneiVoiceSessionService"):(True,VOICE),
    ("service",PREFIX+"PhoneiRecognitionCompatibilityService"):(False,None),
    ("service",PREFIX+"BackgroundWakeService"):(False,None),
}
def require(condition, reason):
    if not condition: raise ValueError(reason)
def run(tool,*args):
    return subprocess.check_output([str(tool),*map(str,args)],text=True,stderr=subprocess.STDOUT)
def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f,"sha256").hexdigest()
def verify_prepared(project):
    provenance=json.loads((project/"candidate-provenance.json").read_text())
    expected=provenance["source_files"]
    actual={str(p.relative_to(project.parent)):sha(p)
            for p in sorted(project.parent.rglob("*"))
            if p.is_file() and project not in p.parents and "__pycache__" not in p.parts}
    require(actual==expected,"prepared source snapshot differs")
    for name,digest in provenance["build_inputs"].items():
        require(sha(project/name)==digest,"candidate build input changed: "+name)
    stage=project/"reader-runtime"
    current={str(p.relative_to(stage)):sha(p) for p in sorted(stage.rglob("*")) if p.is_file()}
    require(current==provenance["reader_staged"],"prepared reader staging differs")
    return provenance
def tree(text):
    stack=[]; roots=[]
    for line in text.splitlines():
        m=re.match(r"^(\s*)E: ([^ ]+)(?: \(line=[0-9]+\))?$",line)
        if m:
            depth=len(m.group(1)); node={"tag":m.group(2),"attrs":{},"children":[]}
            while stack and stack[-1][0]>=depth: stack.pop()
            (stack[-1][1]["children"] if stack else roots).append(node)
            stack.append((depth,node)); continue
        m=re.match(r"^(\s*)A: ([^=(]+)(?:\(0x[0-9a-f]+\))?=(.*)$",line)
        if m:
            require(stack and len(m.group(1))>stack[-1][0],"malformed AAPT xmltree")
            attrs=stack[-1][1]["attrs"]; name=m.group(2)
            require(name not in attrs,"duplicate AAPT attribute")
            attrs[name]=m.group(3)
    require(len(roots)==1,"missing manifest root")
    return roots[0]
def value(node,name):
    raw=node["attrs"].get(name,"")
    m=re.match(r'^"([^"]*)"(?: \(Raw: .*)?$',raw)
    return m.group(1) if m else raw
def is_false(node,name,absent=False):
    raw=node["attrs"].get(name)
    return (raw is None and absent) or raw=="(type 0x12)0x0"
def is_true(node,name):
    return node["attrs"].get(name)=="(type 0x12)0xffffffff"
def one(node,tag):
    children=[n for n in node["children"] if n["tag"]==tag]
    require(len(children)==1,"missing/duplicate "+tag)
    return children[0]
def verify_speech_queries(root):
    """Limit package visibility to the two speech-service intent actions."""
    queries=one(root,"queries")
    intents=queries["children"]
    require(not queries["attrs"] and len(intents)==2,"speech query count/attributes changed")
    actions=[]
    for intent in intents:
        require(intent["tag"]=="intent" and not intent["attrs"] and len(intent["children"])==1,
                "unexpected speech query shape")
        action=one(intent,"action")
        require(set(action["attrs"])=={"android:name"} and not action["children"],
                "unexpected speech query action shape")
        actions.append(value(action,"android:name"))
    require(set(actions)=={"android.speech.RecognitionService","android.intent.action.TTS_SERVICE"},
            "speech query actions changed")
def verify_manifest(root, variant, code, version, debug=False):
    package=IDS[variant]+(".dev" if debug else "")
    require(root["tag"]=="manifest" and value(root,"package")==package,"package mismatch")
    require(value(root,"android:versionCode")=="(type 0x10)0x"+format(code,"x")
            and value(root,"android:versionName")==version,"version mismatch")
    require("android:sharedUserId" not in root["attrs"],"shared UID forbidden")
    require(not any(n["tag"] in ("instrumentation","permission","permission-group","uses-permission-sdk-23") for n in root["children"]),
            "unexpected instrumentation/permission declaration")
    sdk=one(root,"uses-sdk")
    require(value(sdk,"android:minSdkVersion")=="(type 0x10)0x1a"
            and value(sdk,"android:targetSdkVersion")=="(type 0x10)0x24","SDK mismatch")
    perms=[value(n,"android:name") for n in root["children"] if n["tag"]=="uses-permission"]
    require(len(perms)==len(PERMISSIONS) and set(perms)==PERMISSIONS,"permission allowlist mismatch")
    verify_speech_queries(root)
    mic=one(root,"uses-feature")
    require(value(mic,"android:name")=="android.hardware.microphone" and is_false(mic,"android:required"),"hardware feature changed")
    app=one(root,"application")
    require(value(app,"android:label")==("Phonei Dev" if debug else "Phonei"),"label mismatch")
    require(is_true(app,"android:debuggable") if debug else is_false(app,"android:debuggable",True),"debug flag mismatch")
    require(is_false(app,"android:testOnly",True),"test-only app")
    require(is_false(app,"android:allowBackup") and is_false(app,"android:usesCleartextTraffic"),"backup/cleartext flags mismatch")
    require("android:networkSecurityConfig" not in app["attrs"],"unexpected custom network security config")
    seen={}
    for component in app["children"]:
        tag=component["tag"]
        if tag=="meta-data": continue
        key=(tag,value(component,"android:name"))
        require(key in COMPONENTS and key not in seen,"unexpected/duplicate app component")
        exported,permission=COMPONENTS[key]
        require(is_true(component,"android:exported") if exported else is_false(component,"android:exported"),"exported component mismatch")
        require(value(component,"android:permission")== (permission or ""),"component permission mismatch")
        seen[key]=component
    require(set(seen)==set(COMPONENTS),"missing app component")
    updates=seen["receiver",PREFIX+"AppUpdateReceiver"]
    intent_filter=one(updates,"intent-filter")
    require(len(updates["children"])==1 and len(intent_filter["children"])==1
            and value(one(intent_filter,"action"),"android:name")=="android.intent.action.MY_PACKAGE_REPLACED",
            "app replacement receiver must handle only its own update")
    wake=seen["service",PREFIX+"BackgroundWakeService"]
    require(value(wake,"android:foregroundServiceType")=="(type 0x11)0x80"
            and is_true(wake,"android:stopWithTask"),"wake service boundary mismatch")
    compat=seen["service",PREFIX+"PhoneiRecognitionCompatibilityService"]
    require(is_false(compat,"android:enabled"),"recognition compatibility service must stay disabled")
    for service in ("PhoneiVoiceService","PhoneiVoiceSessionService"):
        require(value(seen["service",PREFIX+service],"android:enabled").startswith("@0x"),"voice service API resource gate missing")
    main=seen["activity",PREFIX+"MainActivity"]
    expected={
        ("android.intent.action.MAIN","android.intent.category.LAUNCHER",""),
        ("android.intent.action.ASSIST","android.intent.category.DEFAULT",""),
        ("android.intent.action.SEND","android.intent.category.DEFAULT","text/plain"),
    }
    filters=[]
    for node in main["children"]:
        if node["tag"]!="intent-filter": continue
        action=value(one(node,"action"),"android:name")
        category=value(one(node,"category"),"android:name")
        data=[value(n,"android:mimeType") for n in node["children"] if n["tag"]=="data"]
        require(len(data)<=1,"unexpected activity intent-filter data")
        filters.append((action,category,data[0] if data else ""))
    require(len(filters)==len(expected) and set(filters)==expected,"activity intent filter mismatch")
    return app
def unsigned_zip(apk):
    with zipfile.ZipFile(apk) as z:
        names=z.namelist(); require(len(names)==len(set(names)) and z.testzip() is None,"invalid APK archive")
        require(not any(re.fullmatch(r"META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC))",n,re.I) for n in names),"APK contains v1 signing material")
        with apk.open("rb") as f:
            require(z.start_dir>=16,"invalid APK central directory")
            f.seek(z.start_dir-16)
            require(f.read(16)!=b"APK Sig Block 42","APK contains signing block")
        return set(names)
BACKUP_DOMAINS={"root","file","database","sharedpref","external","device_root",
                "device_file","device_database","device_sharedpref"}
def verify_exclusions(node):
    entries=node["children"]
    require(len(entries)==len(BACKUP_DOMAINS)
            and all(n["tag"]=="exclude" and set(n["attrs"])=={"domain","path"}
                    and value(n,"path")=="." and not n["children"] for n in entries)
            and {value(n,"domain") for n in entries}==BACKUP_DOMAINS,"backup exclusion policy changed")
def verify_backup_rules(root,modern):
    if modern:
        require(root["tag"]=="data-extraction-rules" and len(root["children"])==2,"data extraction rules changed")
        verify_exclusions(one(root,"cloud-backup")); verify_exclusions(one(root,"device-transfer"))
    else:
        require(root["tag"]=="full-backup-content","legacy backup rules changed")
        verify_exclusions(root)
def verify_one(sdk, project, apk, variant, code, version, debug=False):
    tools=sdk/"build-tools/36.0.0"
    names=unsigned_zip(apk)
    run(tools/"zipalign","-c","4",apk)
    root=tree(run(tools/"aapt","dump","xmltree",apk,"AndroidManifest.xml"))
    app=verify_manifest(root,variant,code,version,debug)
    # Preserve source backup refs when present. The dedicated privacy tests
    # verify every compiled exclusion domain after the separate privacy delta.
    import xml.etree.ElementTree as ET
    source=ET.parse(project.parent/"AndroidManifest.xml").getroot().find("application")
    resources=run(tools/"aapt","dump","resources",apk)
    for attr,path in (("fullBackupContent","res/xml/phonei_backup_rules.xml"),
                      ("dataExtractionRules","res/xml/phonei_data_extraction_rules.xml")):
        raw=source.attrib.get("{http://schemas.android.com/apk/res/android}"+attr)
        if raw is not None:
            resource=value(app,"android:"+attr)
            require(resource.startswith("@0x") and path in names,"backup policy resource missing")
            require(re.search(r"spec resource "+re.escape(resource[1:])+r" [^\n]+:xml/"+re.escape(Path(path).stem)+r":",resources),"backup policy reference mismatch")
            verify_backup_rules(tree(run(tools/"aapt","dump","xmltree",apk,path)),attr=="dataExtractionRules")
    badging=run(tools/"aapt","dump","badging",apk)
    require(("application-debuggable" in badging.splitlines())==debug,"APK debug badging mismatch")
    require("launchable-activity: name='com.phonei.app.MainActivity'" in badging,"launcher missing")
    md=tree(run(tools/"aapt","dump","xmltree",apk,"res/xml/phonei_voice_interaction.xml"))
    require(is_false(md,"android:supportsLaunchVoiceAssistFromKeyguard") and is_false(md,"android:supportsLocalInteraction"),"voice metadata boundary changed")
    match=re.search(r"spec resource[^\n]+bool/phonei_voice_session_supported:[^\n]*\n([^\n]*\n){1,8}",resources)
    require(match and "config (default)" in match.group(0) and "d=0x00000000" in match.group(0)
            and "config v31:" in match.group(0) and "d=0xffffffff" in match.group(0),"voice SDK gate changed")
    return {"package":IDS[variant]+(".dev" if debug else ""),"bytes":apk.stat().st_size,
            "sha256":sha(apk),"debuggable":debug,"signed":False,
            "permissions":sorted(PERMISSIONS),"min_sdk":26,"target_sdk":36}
def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--sdk",type=Path,required=True); p.add_argument("--project",type=Path,required=True)
    p.add_argument("--play",type=Path,required=True); p.add_argument("--direct",type=Path,required=True)
    p.add_argument("--development",action="store_true")
    a=p.parse_args()
    prov=json.loads((a.project/"candidate-provenance.json").read_text())
    results={v:verify_one(a.sdk,a.project,apk,v,prov["version_code"],prov["version_name"],a.development)
             for v,apk in (("play",a.play),("direct",a.direct))}
    subprocess.run([sys.executable,str(a.project.parent/"tests/reader/verify_reader_packaging.py"),
                    "--apk",str(a.play),"--apk",str(a.direct),"--deps",str(a.project/"reader-runtime/jars")],check=True)
    print(json.dumps(results,indent=2,sort_keys=True))
if __name__=="__main__":
    try: main()
    except (ValueError,OSError,subprocess.CalledProcessError,zipfile.BadZipFile) as e:
        sys.exit("candidate verification failed: "+str(e))
