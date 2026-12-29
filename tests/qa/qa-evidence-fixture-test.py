"""Synthetic-only regression checks for collect-ux-evidence.py (no ADB/device)."""
from pathlib import Path
from unittest.mock import patch
import json, struct, zlib, tempfile, sys

collector = Path(sys.argv[1] if len(sys.argv)>1 else "scripts/collect-ux-evidence.py")
ns = {"__name__": "qa_test"}
exec(compile(collector.read_text(),str(collector),"exec"),ns)
def chunk(t,b):
    return struct.pack(">I",len(b))+t+b+struct.pack(">I",zlib.crc32(t+b))
png=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack(">IIBBBBB",1,1,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(b'\0\0\0\0'))+chunk(b'IEND',b'')
def fake_pull(args,check):
    assert args[0]=="adb" and args[1]=="pull"
    Path(args[-1]).write_bytes(png)

profile="compact-short-dark-large-font"
def line(key,obj): return key+" "+json.dumps(obj)
def ime(p=profile):
    return {"profile":p,"sdk":36,"type":"INPUT_METHOD","composerAbove":True,"sendAbove":True,"exactDraft":True,"navRestored":True}
def ime_geometry(p=profile):
    return {"profile":p,"sdk":36,"observed":True,"stableValidSamples":3,"samples":12,
            "imeTopPx":570,"viewportBottomPx":570,"editorHeightPx":184,"sendHeightPx":104,"requiredHeightPx":96}
def welcome_geometry(p,label):
    return {"profile":p,"label":label,"surface":"NATIVE_SCROLL","viewportHeightPx":220,"targetWidthPx":580,
            "targetHeightPx":100,"requiredHeightPx":96,"topMarginPx":60,"bottomMarginPx":60,"requiredMarginPx":4,
            "composerHeightPx":184,"sendHeightPx":104,"noOverlap":True}
def locale(p):
    l,f,d=ns["LOCALIZED"][p]
    return {"profile":p,"sdk":36,"language":l,"fixture":f,"direction":d,"navMirroringVerified":True,"draftExact":True,"researchCancelVerified":True,"tasksReturnVerified":True}
def base(p,localized=False):
    shots=ns["LOCALIZED_SHOTS"] if localized else ns["UX_SHOTS"]
    welcome=[] if localized else [line("PHONEI_QA_WELCOME_GEOMETRY",welcome_geometry(p,label)) for label in sorted(ns["WELCOME_LABELS"])]
    return welcome+[line("PHONEI_QA_CONFIG",{"profile":p,"sdk":36,"widthDp":320,"heightDp":568,"fontScale":2,"dark":True})]+([] if localized else [line("PHONEI_QA_TARGET",{"profile":p,"label":"Send ↑","widthDp":48,"heightDp":48})])+["PHONEI_QA_SCREEN "+p+"-"+shot+".png" for shot in sorted(shots)]+["PHONEI_QA_PASS profile="+p+" screenshots="+str(len(shots))+" voice=NOT_REQUESTED"]

count=0
def run(name,p,log,expected,keyboard="false",metadata_check=None):
    global count
    with tempfile.TemporaryDirectory() as d:
        dest=Path(d); logpath=dest/"log"; logpath.write_text("\n".join(log))
        try:
            with patch.object(ns["subprocess"],"run",fake_pull): ns["main"](p,"36",str(logpath),str(dest/"out"),keyboard)
            result=True
            if metadata_check is not None: metadata_check(json.loads((dest/"out"/p/"metadata.json").read_text()))
        except (ValueError,KeyError,TypeError): result=False
        assert result is expected, (name,result,expected)
    count+=1

valid=base(profile)+[line("PHONEI_QA_IME_GEOMETRY",ime_geometry()),line("PHONEI_QA_IME",ime())]
def valid_metadata(m):
    assert m["keyboardGeometry"]==ime_geometry() and len(m["welcomeGeometry"])==3
    assert {obj["label"] for obj in m["welcomeGeometry"]}==ns["WELCOME_LABELS"]
run("real IME valid marker",profile,valid,True,"true",valid_metadata)
run("real IME geometry absent",profile,base(profile)+[line("PHONEI_QA_IME",ime())],False,"true")
run("duplicate IME geometry",profile,valid+[line("PHONEI_QA_IME_GEOMETRY",ime_geometry())],False,"true")
run("welcome missing geometry",profile,[x for x in valid if not x.startswith("PHONEI_QA_WELCOME_GEOMETRY")],False,"true")
run("welcome duplicate geometry",profile,valid+[line("PHONEI_QA_WELCOME_GEOMETRY",welcome_geometry(profile,"Control my phone"))],False,"true")
for key,value in [("targetHeightPx",95),("targetWidthPx",95),("requiredMarginPx",80),("topMarginPx",3),
                  ("bottomMarginPx",3),("viewportHeightPx",82),("composerHeightPx",95),("sendHeightPx",95),
                  ("profile","wrong"),("noOverlap",False),("privateText","unsafe"),("targetHeightPx",True)]:
    bad=welcome_geometry(profile,"Control my phone");bad[key]=value
    log=[line("PHONEI_QA_WELCOME_GEOMETRY",bad) if x.startswith("PHONEI_QA_WELCOME_GEOMETRY ") and "Control my phone" in x else x for x in valid]
    run("welcome geometry malformed "+key,profile,log,False,"true")
for key,value in [("observed",False),("stableValidSamples",2),("samples",1),("imeTopPx",0),("viewportBottomPx",571),
                  ("editorHeightPx",95),("sendHeightPx",95),("sdk",36.0),("privateText","unsafe")]:
    bad=ime_geometry();bad[key]=value
    log=[line("PHONEI_QA_IME_GEOMETRY",bad) if x.startswith("PHONEI_QA_IME_GEOMETRY ") else x for x in valid]
    run("IME geometry malformed or unsafe "+key,profile,log,False,"true")
partial=ime_geometry();partial.update(observed=False,stableValidSamples=0,imeTopPx=0,viewportBottomPx=0,editorHeightPx=-10,sendHeightPx=0)
def partial_metadata(m):
    assert m["outcome"] is None and m["keyboardGeometry"]==partial and m["welcomeGeometry"]==[]
    assert "unsafe failure text" not in json.dumps(m)
run("failed partial numeric evidence archived without raw text",profile,[line("PHONEI_QA_IME_GEOMETRY",partial),"PHONEI_QA_FAIL profile="+profile+" unsafe failure text"],True,"true",partial_metadata)
run("conflicting real fail/pass",profile,valid+["PHONEI_QA_FAIL profile="+profile+" unsafe failure text"],False,"true")
run("duplicate real pass",profile,valid+[next(x for x in valid if x.startswith("PHONEI_QA_PASS "))],False,"true")
run("real IME absent",profile,base(profile),False,"true")
run("IME unrequested",profile,valid,False)
run("IME duplicate",profile,valid+[line("PHONEI_QA_IME",ime())],False,"true")
for k,v in [("type","FAKE"),("sdk",36.0),("composerAbove",False),("exactDraft",1),("profile","wrong"),("privateContent","unsafe")]:
    item=ime();item[k]=v
    run("IME malformed "+k,profile,base(profile)+[line("PHONEI_QA_IME_GEOMETRY",ime_geometry()),line("PHONEI_QA_IME",item)],False,"true")
for p in ns["LOCALIZED"]:
    good=base(p,True)+[line("PHONEI_QA_LOCALE",locale(p))]
    run("locale valid "+p,p,good,True)
    run("locale absent "+p,p,base(p,True),False)
    bad=locale(p);bad["direction"]="RTL" if bad["direction"]=="LTR" else "LTR"
    run("locale wrong direction "+p,p,base(p,True)+[line("PHONEI_QA_LOCALE",bad)],False)
    run("locale missing screenshot "+p,p,[x for x in good if "localized-home.png" not in x],False)
    run("locale wrong width "+p,p,[x.replace('"widthDp": 320','"widthDp": 360') for x in good],False)
print("SYNTHETIC_COLLECTOR_FIXTURES",count,"PASS")
