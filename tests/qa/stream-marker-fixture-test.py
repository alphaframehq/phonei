"""Strict installed stream result parser regression: synthetic logs only, no ADB."""
from pathlib import Path
import tempfile,subprocess,sys
runner=Path(sys.argv[1] if len(sys.argv)>1 else "scripts/run-phonei-stream-emulator-qa.sh")
text=runner.read_text()
anchor="# Android prints stream results inline"
if text.count(anchor)!=1:raise AssertionError("Expected unique safe parser boundary")
tail=text[text.index(anchor):]
success="PHONEI_STREAM_UI_PASS realTls=true prefixBeforeRelease=true cancelledUpstream=true exactFinalCommit=true freshRequest=true homeCancelled=true calls=4 tts=NOT_TESTED"
previous=success.replace(" homeCancelled=true calls=4", " calls=3")
cases=[
("old success without lifecycle",previous+"\nINSTRUMENTATION_CODE: -1\n",0,False),
("home lifecycle failed","PHONEI_STREAM_UI_FAIL stage=Home drops real pending stream type=AssertionError\nINSTRUMENTATION_CODE: 0\n",0,False),
("bare success",success+"\nINSTRUMENTATION_CODE: -1\n",0,True),
("inline success","INSTRUMENTATION_RESULT: stream="+success+"\r\nINSTRUMENTATION_CODE: -1\r\n",0,True),
("separated success","INSTRUMENTATION_RESULT: stream=\n"+success+"\nINSTRUMENTATION_CODE: -1\n",0,True),
("failure inline","INSTRUMENTATION_RESULT: stream=PHONEI_STREAM_UI_FAIL stage=real gateway setup type=AssertionError\nINSTRUMENTATION_CODE: 0\n",0,False),
("pass wrong code",success+"\nINSTRUMENTATION_CODE: 0\n",0,False),
("pass nonzero adb",success+"\nINSTRUMENTATION_CODE: -1\n",1,False),
("pass duplicate",success+"\n"+success+"\nINSTRUMENTATION_CODE: -1\n",0,False),
("pass mixed result",success+"\nINSTRUMENTATION_CODE: 0\nINSTRUMENTATION_CODE: -1\n",0,False),
("pass mixed failure",success+"\nPHONEI_STREAM_UI_FAIL stage=startup type=AssertionError\nINSTRUMENTATION_CODE: -1\n",0,False),
("unsafe line","PHONEI_STREAM_UI_FAIL stage=unknown secret value type=AssertionError\nINSTRUMENTATION_CODE: 0\n",0,False),
("no stage crash","shortMsg=Process crashed\nINSTRUMENTATION_CODE: 0\n",0,False),
]
for label,log,status,expected in cases:
    with tempfile.TemporaryDirectory() as d:
        path=Path(d)
        (path/"qa.log").write_bytes(log.encode())
        (path/"parser.sh").write_text(tail)
        r=subprocess.run(["bash","-c",'set -euo pipefail; tmp="$1"; status="$2"; source "$3"',"test",d,str(status),str(path/"parser.sh")],capture_output=True,text=True)
        assert (r.returncode==0)==expected,(label,r.returncode,r.stdout,r.stderr)
        assert "unknown secret value" not in r.stdout
        if label=="failure inline":assert "stage=real gateway setup type=AssertionError" in r.stdout
print("STREAM_MARKER_PARSER_FIXTURES",len(cases),"PASS")
