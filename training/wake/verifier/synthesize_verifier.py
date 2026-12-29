#!/usr/bin/env python3
"""Independent synthetic enrollment/verification set. Use only reviewed local Piper."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib,json,os,subprocess,time
from pathlib import Path
import numpy as np
from scipy.io import wavfile
from synthesize_piper import MODEL_SHA,CONFIG_SHA,RUNTIME_SHA,ORT_SHA,sha

# Never reuse a previously consumed speaker ID or smoke voice.
PREVIOUS={339,3,648,795,857,228,259,755,425,894,457,18,769,849,689,758,
          586,448,178,623,707,88,678,724,882,675,14,137}
PROBES=[
    ("enroll-0","enroll","Hey foe knee"),("enroll-1","enroll","Hey foe knee"),("enroll-2","enroll","Hey foe knee"),
    ("same-0","positive","Hey foe knee"),("same-1","positive","Hey foe knee"),("same-2","positive","Hey foe knee"),
    ("same-3","positive","Hey foe nee"),
    ("alternate-0","alternative_pronunciation","Hey foe nigh"),("alternate-1","alternative_pronunciation","Hey foe now"),
    ("bare-name","hard_negative","foe knee"),("phone","hard_negative","Hey phone"),
    ("pony","hard_negative","Hey pony"),("phone-call","hard_negative","Hey phone call"),
    ("phone-on","hard_negative","Hey phone on"),("phone-please","hard_negative","Hey phone please"),
    ("wrong-prefix","hard_negative","Hi foe knee"),("ordinary","hard_negative","Please open settings"),
    ("homophone","acoustic_ambiguity","Hey phony"),("quoted","context_ambiguity","She said hey foe knee")
]


def main():
    p=argparse.ArgumentParser()
    p.add_argument("--model",type=Path,required=True);p.add_argument("--config",type=Path,required=True)
    p.add_argument("--runtime",type=Path,required=True);p.add_argument("--out",type=Path,required=True)
    a=p.parse_args();a.model=a.model.resolve();a.config=a.config.resolve();a.runtime=a.runtime.resolve();a.out=a.out.resolve()
    if (sha(a.model),sha(a.config),sha(a.runtime/"piper"),sha(a.runtime/"libonnxruntime.so.1.14.1"))!=(MODEL_SHA,CONFIG_SHA,RUNTIME_SHA,ORT_SHA):
        raise ValueError("Reviewed Piper assets mismatch")
    cfg=json.loads(a.config.read_text())
    if cfg["num_speakers"]!=904 or cfg["audio"]["sample_rate"]!=22050:raise ValueError("Wrong voice model")
    a.out.mkdir(parents=True,exist_ok=True)
    ids=np.random.default_rng(310031).choice(sorted(set(range(904))-PREVIOUS),size=7,replace=False).tolist()
    split={"development_speakers":ids[:3],"fresh_test_speakers":ids[3:]}
    (a.out/"split.json").write_text(json.dumps(split,indent=2)+"\n")
    records=[]
    for group,voices in split.items():
        for sid in voices:
            for name,role,text in PROBES:
                file=hashlib.sha256((str(sid)+chr(0)+name).encode()).hexdigest()+".wav"
                records.append({"speaker_id":sid,"group":group,"probe":name,"role":role,"text":text,"file":file})
    def usable(rec):
        path=a.out/rec["file"]
        try:
            with path.open("rb") as f:header=f.read(12)
            if header[:4]!=b"RIFF" or int.from_bytes(header[4:8],"little")+8!=path.stat().st_size:return False
            rate,pcm=wavfile.read(path);return rate==22050 and pcm.dtype==np.int16 and pcm.ndim==1 and len(pcm)>2000
        except (OSError,ValueError):return False
    pending=[r for r in records if not usable(r)]
    print("Fresh synthetic identities:",split,"utterances",len(records),"pending",len(pending),flush=True)
    start=time.time()
    def batch(index):
        subset=pending[index::2]
        if not subset:return
        allowed=sorted(os.sched_getaffinity(0));piece=allowed[index*2:(index+1)*2] or allowed
        cmd=["taskset","-c",",".join(map(str,piece)),str(a.runtime/"piper"),"--model",str(a.model),
             "--config",str(a.config),"--json_input"]
        env=os.environ.copy();env["LD_LIBRARY_PATH"]=str(a.runtime);env["ORT_DISABLE_TELEMETRY"]="1";env["OMP_NUM_THREADS"]="2"
        data="\n".join(json.dumps({"text":r["text"],"speaker_id":r["speaker_id"],"output_file":str(a.out/r["file"])})for r in subset)+"\n"
        with (a.out/f"batch-{index}.log").open("w") as log:
            subprocess.run(cmd,input=data,text=True,env=env,stdout=log,stderr=log,check=True,timeout=1000)
    with ThreadPoolExecutor(max_workers=2) as pool:list(pool.map(batch,range(2)))
    for r in records:
        if not usable(r):raise ValueError("Missing or incomplete synthetic waveform")
        rate,audio=wavfile.read(a.out/r["file"])
        r.update(samples=len(audio),sample_rate=rate,sha256=sha(a.out/r["file"]))
    for sid in ids:
        repeated=[r["sha256"] for r in records if r["speaker_id"]==sid and r["role"] in ("enroll","positive")]
        if len(set(repeated))!=len(repeated):raise ValueError("Enrollment/positive waveform duplicate, independence failed")
    m={"schema":"phonei-frozen-verifier-synthetic-v1","speaker_split_seed":310031,**split,
       "excluded_prior_speaker_ids":sorted(PREVIOUS),"model_sha256":MODEL_SHA,"config_sha256":CONFIG_SHA,
       "piper_runtime_sha256":RUNTIME_SHA,"linux_ort_1_14_1_sha256":ORT_SHA,"records":records,
       "duration_seconds":round(time.time()-start,2),"source":"Independent stochastic stock Piper synthesis, no real voice"}
    (a.out/"manifest.json").write_text(json.dumps(m,indent=2)+"\n")
    print("Actual independent waveform count",len(records),"all enrollment/positive hashes distinct",flush=True)


if __name__=="__main__":main()
