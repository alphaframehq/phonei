#!/usr/bin/env python3
"""Seal Piper train/validation waveforms when ready, excluding fresh test files."""
import argparse,hashlib,json,time
from pathlib import Path
from scipy.io import wavfile
import numpy as np
from synthesize_piper import POSITIVES,NEGATIVES,MODEL_SHA,CONFIG_SHA,RUNTIME_SHA,ORT_SHA,sha

def main():
    p=argparse.ArgumentParser();p.add_argument("--cache",type=Path,required=True);p.add_argument("--timeout",type=int,default=1200);a=p.parse_args()
    root=a.cache;split=json.loads((root/"split.json").read_text());records=[]
    for key in ("train_speaker_ids","validation_speaker_ids"):
        for i,speaker in enumerate(split[key]):
            selected=("Hey phone","Hey pony","Hey phone call",("Phonei","Phonai","Phonau")[i%3],
                      ("Hey funny","Hey honey")[i%2],("Hi Phonei","My phone","Please open settings")[i%3])
            for phrase,text in {**POSITIVES,**{k:NEGATIVES[k]for k in selected}}.items():
                file=hashlib.sha256((str(speaker)+"\0"+phrase).encode()).hexdigest()+".wav"
                records.append({"speaker_id":speaker,"voice":"piper-"+str(speaker),"split":key,"phrase":phrase,"text":text,"file":file})
    deadline=time.monotonic()+a.timeout
    unfinished=list(records)
    while unfinished:
        next=[]
        for r in unfinished:
            try:
                path=root/r["file"]
                head=path.open("rb").read(12);size=path.stat().st_size
                if head[:4]!=b"RIFF" or int.from_bytes(head[4:8],"little")+8!=size:raise ValueError("Incomplete RIFF write")
                rate,pcm=wavfile.read(path)
                if rate!=22050 or pcm.dtype!=np.int16 or pcm.ndim!=1 or len(pcm)<2000:raise ValueError("Wave incomplete")
                # File producer writes complete WAV headers before audio; check actual
                # length and hash, then reconfirm unchanged in the sealed manifest.
                r.update(samples=len(pcm),sample_rate=rate,sha256=sha(path))
            except (OSError,ValueError):next.append(r)
        unfinished=next
        if unfinished:
            if time.monotonic()>=deadline:raise RuntimeError("Train/validation synthesis not ready")
            print("Remaining sealed train/validation waveforms:",len(unfinished),flush=True);time.sleep(10)
    m={"schema":"phonei-piper-synthetic-v1","phase":"sealed training/validation only","test_records_excluded":True,
       "model_sha256":MODEL_SHA,"config_sha256":CONFIG_SHA,"runtime_sha256":RUNTIME_SHA,
       "ort_linux_1_14_1_sha256":ORT_SHA,"speaker_split_seed":171017,**split,"records":records}
    (root/"train-validation-manifest.json").write_text(json.dumps(m,indent=2)+"\n")
    print("Train/validation manifest sealed:",len(records),"waveforms; no test files read",flush=True)
if __name__=="__main__":main()
