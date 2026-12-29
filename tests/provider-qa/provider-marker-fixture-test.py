"""Strict synthetic provider QA result markers; host-only, no ADB."""
from pathlib import Path
import tempfile,subprocess,sys
runner=Path(sys.argv[1] if len(sys.argv)>1 else 'run-phonei-provider-picker-emulator-qa.sh')
text=runner.read_text();anchor='    # Strict synthetic markers only;';end='    cleanup_profile\ndone'
assert text.count(anchor)==text.count(end)==1
parser=text[text.index(anchor):text.index(end)]
def marker(p='openrouter'):
    return f'PHONEI_PROVIDER_PICKER_PASS provider={p} actualReviews=true explicitModel=true noAutoSelect=true noAccidentalSend=true fixtureLists={1 if p=="custom" else 2} fixtureTests=5 editInvalidatesInFlight=true staleCatalogCleared=true realTls=true'
fail='PHONEI_PROVIDER_PICKER_FAIL stage=active model edit cancels stale test type=AssertionError'
good=marker();code='\nINSTRUMENTATION_CODE: -1\n'
cases=[('valid bare','openrouter',good+code,0,True),('valid inline','gemini','INSTRUMENTATION_RESULT: stream='+marker('gemini')+'\r\nINSTRUMENTATION_CODE: -1\r\n',0,True),
 ('valid custom separated','custom','INSTRUMENTATION_RESULT: stream=\n'+marker('custom')+code,0,True),
 ('wrong provider','gemini',good+code,0,False),('wrong list count','custom',marker('custom').replace('fixtureLists=1','fixtureLists=2')+code,0,False),
 ('missing held edit proof','openrouter',good.replace('editInvalidatesInFlight=true','editInvalidatesInFlight=false')+code,0,False),
 ('duplicate pass','openrouter',good+'\n'+good+code,0,False),('wrong code','openrouter',good+'\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('nonzero adb','openrouter',good+code,1,False),('duplicate code','openrouter',good+code+code,0,False),
 ('failure inline','openrouter','INSTRUMENTATION_RESULT: stream='+fail+'\nINSTRUMENTATION_CODE: 0\n',0,False),
 ('mixed fail pass','openrouter',good+'\n'+fail+code,0,False),('timeout count failure','custom','INSTRUMENTATION_RESULT: stream=PHONEI_PROVIDER_PICKER_FAIL stage=test reviewed timeout count type=AssertionError\nPHONEI_PROVIDER_PICKER_STATE provider=custom calls=4 lists=1 generations=3 rejected=0 timeoutMode=0 cancelMode=0\nINSTRUMENTATION_CODE: 0\n',0,False),('unsafe diagnostic','openrouter','PHONEI_PROVIDER_PICKER_FAIL stage=private key fixture type=AssertionError\nINSTRUMENTATION_CODE: 0\n',0,False)]
for name,profile,log,status,ok in cases:
    with tempfile.TemporaryDirectory() as d:
        p=Path(d);(p/(profile+'.log')).write_bytes(log.encode());(p/'parser.sh').write_text(parser)
        r=subprocess.run(['bash','-c','set -euo pipefail; tmp="$1"; profile="$2"; status="$3"; source "$4"','fixture',d,profile,str(status),str(p/'parser.sh')],capture_output=True,text=True)
        assert (r.returncode==0)==ok,(name,r.returncode,r.stdout,r.stderr)
        assert 'private key fixture' not in r.stdout
        if name=='failure inline':assert fail in r.stdout
        if name=='timeout count failure':assert 'stage=test reviewed timeout count type=AssertionError' in r.stdout and 'timeoutMode=0' in r.stdout
print('PROVIDER_PICKER_MARKER_FIXTURES',len(cases),'PASS')
