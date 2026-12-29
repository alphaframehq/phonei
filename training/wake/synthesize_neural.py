#!/usr/bin/env python3
"""Optional local-only neural TTS cache for synthetic Phonei KWS. No model API."""
import argparse
from concurrent.futures import ProcessPoolExecutor
import hashlib
import json
import os
import sys
# ONNX Runtime official builds enable telemetry by default. Disable all 1DS
# telemetry before *any* ORT import; never act on external network here.
os.environ['ORT_DISABLE_TELEMETRY']='1'
from pathlib import Path
import time
import numpy as np

MODEL_SHA="6e742170d309016e5891a994e1ce1559c702a2ccd0075e67ef7157974f6406cb"
VOICES_SHA="bca610b8308e8d99f32e6fe4197e7ec01679264efed0cac9140fe9c29f1fbf7d"
TRAIN_VOICES=("af_heart","am_michael","bf_emma","hm_omega")
TEST_VOICES=("af_sarah","hm_psi")
POSITIVES={
    "Hey Phonei":"hˈeɪ fˈoʊni","Hey Phonai":"hˈeɪ fˈoʊnaɪ","Hey Phonau":"hˈeɪ fˈoʊnaʊ",
    "Hey foe nee":"hˈeɪ fˈoʊn i","Hey foe nigh":"hˈeɪ fˈoʊn aɪ","Hey foe now":"hˈeɪ fˈoʊn aʊ"}
NEGATIVES={"Phonei":"fˈoʊni","Phonai":"fˈoʊnaɪ","Phonau":"fˈoʊnaʊ",
           "Hey phone":None,"Hey pony":None,"Hey funny":None,"Hey honey":None,
           "Hey phone call":None,"My phone":None,"Hey there":None,"Please open settings":None}
AMBIG={"Hey phony":None}
_worker=None
_directory=None


def sha(path):
    with path.open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()


def init(model,voices,directory,threads):
    global _worker,_directory
    if 'onnxruntime' in sys.modules:
        raise RuntimeError('ORT must not be initialized before telemetry opt-out')
    import onnxruntime as ort
    ort.disable_telemetry_events()
    from kokoro_onnx import Kokoro
    options=ort.SessionOptions()
    options.intra_op_num_threads=threads;options.inter_op_num_threads=1
    session=ort.InferenceSession(str(model),sess_options=options,providers=["CPUExecutionProvider"])
    _worker=Kokoro.from_session(session,str(voices))
    _directory=Path(directory)


def generate(record):
    voice,phrase,phonemes=record
    name=hashlib.sha256((voice+"\0"+phrase).encode()).hexdigest()+".npy"
    dest=_directory/name
    if dest.exists():
        a=np.load(dest,allow_pickle=False)
    else:
        lang="en-gb" if voice.startswith(("bf_","bm_")) else "en-us"
        # Hindi preset styles render reviewed English phonemes, not a custom voice
        # clone or an assertion that the pronunciation represents all Indian accents.
        a,rate=_worker.create(phonemes if phonemes else phrase,voice=voice,
                              speed=1.0,lang=lang,is_phonemes=phonemes is not None)
        a=np.asarray(a,np.float32).reshape(-1)
        if rate!=24000 or not len(a) or not np.isfinite(a).all() or np.max(np.abs(a))<1e-5:
            raise RuntimeError("Invalid neural TTS waveform")
        np.save(dest,a,allow_pickle=False)
    return {"voice":voice,"phrase":phrase,"ipa":phonemes,"file":name,
            "samples":len(a),"sample_rate":24000,"sha256":sha(dest)}


def main():
    p=argparse.ArgumentParser();p.add_argument("--model",required=True,type=Path)
    p.add_argument("--voices",required=True,type=Path);p.add_argument("--out",required=True,type=Path)
    p.add_argument("--workers",type=int,default=2);p.add_argument("--threads",type=int,default=2)
    a=p.parse_args()
    if not 1<=a.workers<=3 or not 1<=a.threads<=3:raise ValueError("Bounded CPU concurrency")
    if sha(a.model)!=MODEL_SHA or sha(a.voices)!=VOICES_SHA:raise ValueError("Reviewed asset hash mismatch")
    a.out.mkdir(parents=True,exist_ok=True)
    voice_ids=TRAIN_VOICES+TEST_VOICES
    pack=np.load(a.voices,allow_pickle=False)
    styles={v:hashlib.sha256(np.asarray(pack[v],np.float32).tobytes()).hexdigest() for v in voice_ids}
    pack.close()
    pending=[(v,p,t) for v in voice_ids for p,t in {**POSITIVES,**NEGATIVES,**AMBIG}.items()]
    start=time.time();records=[]
    with ProcessPoolExecutor(max_workers=a.workers,initializer=init,
                             initargs=(a.model,a.voices,a.out,a.threads)) as pool:
        for index,record in enumerate(pool.map(generate,pending),1):
            records.append(record)
            if index%6==0 or index==len(pending):print(f"Neural preset synthesis {index}/{len(pending)}",flush=True)
    manifest={"schema":"phonei-neural-tts-cache-v1","runtime":"kokoro-onnx==0.4.9, CPU only","telemetry_opt_out":"ORT_DISABLE_TELEMETRY=1 before initialization",
              "model_sha256":MODEL_SHA,"voices_sha256":VOICES_SHA,
              "training_voices":list(TRAIN_VOICES),"heldout_voices":list(TEST_VOICES),
              "style_array_sha256":styles,"records":records,"duration_seconds":round(time.time()-start,2)}
    (a.out/"manifest.json").write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+"\n")
    print("Verified neural synthesis complete",len(records),flush=True)


if __name__=="__main__":main()
