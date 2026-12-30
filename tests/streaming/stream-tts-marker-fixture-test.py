"""Strict installed TTS marker parser regression: synthetic logs only, no ADB/audio."""
from pathlib import Path
import tempfile,subprocess,sys
runner=Path(sys.argv[1] if len(sys.argv)>1 else 'scripts/run-phonei-stream-tts-emulator-qa.sh')
text=runner.read_text()
anchor='# Fixed synthetic markers only.'
if text.count(anchor)!=1: raise AssertionError('Expected unique safe parser boundary')
tail=text[text.index(anchor):]
success='PHONEI_STREAM_TTS_PASS realTls=true actualEngine=true offlineVoice=true startBeforeTerminal=true doneCallbacks=true stopAcknowledged=true noStaleState=true freshGeneration=true captionExact=true calls=3 acousticOutput=NOT_MEASURED'
blocked='PHONEI_STREAM_TTS_BLOCKED reason=NO_OFFLINE_VOICE state=NO_OFFLINE_VOICE diagnostic=NO_OFFLINE_VOICE initReadyMs=-1 dispatchMs=-1 startMs=-1 failureMs=95'
fail='PHONEI_STREAM_TTS_FAIL stage=TTS actual Stop while speaking type=AssertionError probe=LIVE_SPEECH state=START_TIMEOUT diagnostic=START_DEADLINE initReadyMs=12 dispatchMs=14 startMs=-1 failureMs=5014'
cases=[
 ('bare success',success+'\nINSTRUMENTATION_CODE: -1\n',0,True),
 ('inline success','INSTRUMENTATION_RESULT: stream='+success+'\r\nINSTRUMENTATION_CODE: -1\r\n',0,True),
 ('separated success','INSTRUMENTATION_RESULT: stream=\n'+success+'\nINSTRUMENTATION_CODE: -1\n',0,True),
 ('blocked result','INSTRUMENTATION_RESULT: stream='+blocked+'\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('blocked even success code',blocked+'\nINSTRUMENTATION_CODE: -1\n',0,False),
 ('ordinary failure','INSTRUMENTATION_RESULT: stream='+fail+'\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('pass wrong code',success+'\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('pass nonzero adb',success+'\nINSTRUMENTATION_CODE: -1\n',1,False),
 ('duplicate pass',success+'\n'+success+'\nINSTRUMENTATION_CODE: -1\n',0,False),
 ('mixed result',success+'\nINSTRUMENTATION_CODE: 0\nINSTRUMENTATION_CODE: -1\n',0,False),
 ('mixed valid fail',success+'\n'+fail+'\nINSTRUMENTATION_CODE: -1\n',0,False),
 ('mixed blocked',success+'\n'+blocked+'\nINSTRUMENTATION_CODE: -1\n',0,False),
 ('unsafe line','PHONEI_STREAM_TTS_FAIL stage=unknown secret value type=AssertionError\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('unsafe probe',fail.replace('LIVE_SPEECH','unknown secret value')+'\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('mixed unknown probe',success+'\n'+fail.replace('LIVE_SPEECH','unknown secret value')+'\nINSTRUMENTATION_CODE: -1\n',0,False),
 ('unsafe diagnosis',fail.replace('START_DEADLINE','unrestricted secret')+'\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('unsafe timing',fail.replace('5014','raw content')+'\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('mixed unsafe diagnosis',success+'\n'+fail.replace('START_DEADLINE','unrestricted secret')+'\nINSTRUMENTATION_CODE: -1\n',0,False),
 ('process crash','shortMsg=Process crashed\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('acoustic claim not allowed',success.replace('NOT_MEASURED','VERIFIED')+'\nINSTRUMENTATION_CODE: -1\n',0,False),
]
for label,log,status,expected in cases:
    with tempfile.TemporaryDirectory() as d:
        path=Path(d);(path/'qa.log').write_bytes(log.encode());(path/'parser.sh').write_text(tail)
        p=subprocess.run(['bash','-c','set -euo pipefail; tmp="$1"; status="$2"; source "$3"','test',d,str(status),str(path/'parser.sh')],capture_output=True,text=True)
        assert (p.returncode==0)==expected,(label,p.returncode,p.stdout,p.stderr)
        assert 'unknown secret value' not in p.stdout and 'unrestricted secret' not in p.stdout and 'raw content' not in p.stdout
        if label=='blocked result': assert blocked in p.stdout
        if label=='ordinary failure': assert fail in p.stdout
        if label=='process crash': assert 'PHONEI_STREAM_TTS_PROCESS_CRASH' in p.stdout
print('STREAM_TTS_MARKER_PARSER_FIXTURES',len(cases),'PASS')
