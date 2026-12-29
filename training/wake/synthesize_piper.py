#!/usr/bin/env python3
"""Generate newly split local-only Piper preset speech. No network or user recording."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import os
import subprocess
import time
import numpy as np
from scipy.io import wavfile

MODEL_SHA="9127a559e11603f10b366d1a20ac7426826081dbc521de4c2420c57728d73f0f"
CONFIG_SHA="2efdc6d7f954588b8180132cbd9b8001933fdd00932c92bc92fd0d2028a9eb3d"
RUNTIME_SHA="a99c161729332201763c8618de5e1cf4ceabc67b98a2f3f746443f0cdf3a4fd6"
ORT_SHA="9a6828636dd7bed5887e6ce898cac1010cbbd593e6931b63423d189d42165434"
POSITIVES={"Hey Phonei":"Hey foe knee","Hey Phonai":"Hey foe nigh","Hey Phonau":"Hey foe now"}
NEGATIVES={"Phonei":"foe knee","Phonai":"foe nigh","Phonau":"foe now","Hey phone":"Hey phone",
           "Hey pony":"Hey pony","Hey phone call":"Hey phone call","Hey funny":"Hey funny",
           "Hey honey":"Hey honey","Hi Phonei":"Hi foe knee","My phone":"My phone",
           "Please open settings":"Please open settings"}
NOVEL={"Hey phone please":"Hey phone please","Hey pony call":"Hey pony call",
       "Hey phone on":"Hey phone on","Hey Fiona":"Hey Fiona"}
AMBIG={"Hey phony":"Hey phony"}


def sha(path):
    with Path(path).open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()


def main():
    p=argparse.ArgumentParser()
    p.add_argument("--model",type=Path,required=True);p.add_argument("--config",type=Path,required=True)
    p.add_argument("--runtime",type=Path,required=True);p.add_argument("--out",type=Path,required=True)
    a=p.parse_args();a.model=a.model.resolve();a.config=a.config.resolve();a.runtime=a.runtime.resolve();a.out=a.out.resolve()
    if (sha(a.model),sha(a.config),sha(a.runtime/"piper"),sha(a.runtime/"libonnxruntime.so.1.14.1"))!=(MODEL_SHA,CONFIG_SHA,RUNTIME_SHA,ORT_SHA):
        raise ValueError("Pinned Piper assets failed verification")
    config=json.loads(a.config.read_text())
    if config["num_speakers"]!=904 or config["audio"]["sample_rate"]!=22050:raise ValueError("Wrong model")
    a.out.mkdir(parents=True,exist_ok=True)
    ids=np.random.default_rng(171017).choice(904,26,replace=False).tolist()
    splits={"train_speaker_ids":ids[:16],"validation_speaker_ids":ids[16:20],"test_speaker_ids":ids[20:26]}
    # Freeze split before synthesizing any waveform; no output-derived selection.
    (a.out/"split.json").write_text(json.dumps(splits,indent=2)+"\n")
    records=[]
    for split,speakers in splits.items():
        for index,speaker in enumerate(speakers):
            # Bounded reduced corpus: preserve 3 wake pronunciation variants
            # and all three key near phrases for every speaker. Rotate remaining
            # negatives across train/validation; test speakers receive all novel
            # phrases and the ambiguity probe. Split is unchanged and presealed.
            if split=="test_speaker_ids":
                prompts={**POSITIVES,**NEGATIVES,**NOVEL,**AMBIG}
            else:
                selected=("Hey phone","Hey pony","Hey phone call",
                          ("Phonei","Phonai","Phonau")[index%3],
                          ("Hey funny","Hey honey")[index%2],
                          ("Hi Phonei","My phone","Please open settings")[index%3])
                prompts={**POSITIVES,**{key:NEGATIVES[key] for key in selected}}
            for phrase,text in prompts.items():
                filename=hashlib.sha256((str(speaker)+"\0"+phrase).encode()).hexdigest()+".wav"
                records.append({"speaker_id":speaker,"voice":"piper-"+str(speaker),"split":split,
                                "phrase":phrase,"text":text,"file":filename})
    def usable(r):
        try:
            rate,x=wavfile.read(a.out/r["file"])
            return rate==22050 and x.dtype==np.int16 and x.ndim==1 and len(x)>2000
        except (OSError,ValueError):return False
    pending=[r for r in records if not usable(r)]
    print("Reduced sealed split:",len(records),"planned,",len(records)-len(pending),"cached,",len(pending),"remaining",flush=True)
    start=time.time()
    def batch(index):
        subset=pending[index::2]
        if not subset:return
        # Separate CPU processes, locally bounded affinity; no network or shell.
        allowed=sorted(os.sched_getaffinity(0))
        piece=allowed[index*2:(index+1)*2]
        if not piece:piece=allowed
        exe=["taskset","-c",",".join(map(str,piece)),str(a.runtime/"piper"),
             "--model",str(a.model),"--config",str(a.config),"--json_input"]
        env=os.environ.copy();env["LD_LIBRARY_PATH"]=str(a.runtime)
        env["ORT_DISABLE_TELEMETRY"]="1";env["OMP_NUM_THREADS"]="2"
        data="\n".join(json.dumps({"text":r["text"],"speaker_id":r["speaker_id"],
                                    "output_file":str(a.out/r["file"])})for r in subset)+"\n"
        with (a.out/f"piper-batch-{index}.log").open("w") as log:
            subprocess.run(exe,input=data,text=True,stdout=log,stderr=log,env=env,check=True,timeout=1200)
    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(batch,range(2)))
    for r in records:
        f=a.out/r["file"];rate,pcm=wavfile.read(f)
        if rate!=22050 or pcm.dtype!=np.int16 or pcm.ndim!=1 or len(pcm)==0:
            raise ValueError("WAV format check failed")
        r.update(samples=len(pcm),sample_rate=rate,sha256=sha(f))
    manifest={"schema":"phonei-piper-synthetic-v1","model_sha256":MODEL_SHA,"config_sha256":CONFIG_SHA,
              "runtime_sha256":RUNTIME_SHA,"ort_linux_1_14_1_sha256":ORT_SHA,
              "speaker_split_seed":171017,**splits,"records":records,"duration_seconds":round(time.time()-start,2),
              "telemetry":"Bundled Linux ORT 1.14.1 documentation reports telemetry only on Windows; opt-out env additionally set"}
    (a.out/"manifest.json").write_text(json.dumps(manifest,indent=2)+"\n")
    print("Actual Piper synthetic utterances:",len(records),"train/val/test distinct speaker IDs",*[len(v)for v in splits.values()],
          "elapsed",manifest["duration_seconds"],flush=True)


if __name__=="__main__":main()
