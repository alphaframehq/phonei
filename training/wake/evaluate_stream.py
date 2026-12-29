#!/usr/bin/env python3
"""Evaluate 100 ms streaming cadence on independent synthetic negative/positive streams."""
import argparse
import json
from pathlib import Path
import hashlib
import numpy as np
from train import (RATE,N,FRAMES,POOL,HANN,FILTER,NEGATIVES,NOVEL,POSITIVES,TEST_VOICES,
                   build_cache,augment,noise,pcm16,normalize,infer)


def streaming_features(pcm):
    frames=np.lib.stride_tricks.sliding_window_view(pcm,400)[::160]
    count=len(frames)
    if count<FRAMES:return np.empty((0,POOL),np.float32)
    mel=np.empty((count,40),np.float32)
    for start in range(0,count,2048):
        f=frames[start:start+2048].astype(np.float32)/32768
        spec=np.fft.rfft(f*HANN,512,axis=1)
        power=(spec.real**2+spec.imag**2).astype(np.float32)
        mel[start:start+len(f)]=np.log(np.maximum(power@FILTER,1e-10))
    # Java's first prediction after frame 148; then every 10 new frames (100ms).
    windows=np.lib.stride_tricks.sliding_window_view(mel,FRAMES,axis=0)[::10].transpose(0,2,1)
    return windows.reshape(len(windows),37,4,20,2).mean(axis=(2,4)).reshape(-1,POOL).astype(np.float32)


def probabilities(pcm,model):
    x=streaming_features(pcm)
    if not len(x):return np.empty((0,3),np.float32)
    _,probs=infer(normalize(x,np.asarray(model["mean"],np.float32),
                           np.asarray(model["std"],np.float32)), model["layers"])
    return probs


def events(probs,threshold,consecutive):
    streak=0;result=[]
    for index,p in enumerate(probs):
        match=p[0]>=threshold and p[0]>p[1] and p[0]>p[2]
        streak=streak+1 if match else 0
        if streak>=consecutive:
            result.append(1.495+index*.1);streak=0
    return result


def cooldown_events(matches,seconds=30):
    kept=[]
    for t in matches:
        if not kept or t-kept[-1]>=seconds:kept.append(t)
    return kept


def mixed_negative(cache,voices,rng):
    v=str(rng.choice(voices));p=str(rng.choice(NEGATIVES+NOVEL))
    a=augment(cache[v,p],rng,1).astype(np.float32)/32768
    if rng.random()<.4:
        v=str(rng.choice(voices));p=str(rng.choice(NEGATIVES+NOVEL))
        b=augment(cache[v,p],rng,1).astype(np.float32)/32768
        a+=b*rng.uniform(.15,.75)
    return pcm16(a)


def main():
    parser=argparse.ArgumentParser();parser.add_argument("--model",type=Path,required=True)
    parser.add_argument("--tts-cache",type=Path,required=True);parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--seconds",type=int,default=600);parser.add_argument("--positive-events",type=int,default=150)
    args=parser.parse_args()
    if not 60<=args.seconds<=3600 or not 10<=args.positive_events<=500:parser.error("bounded synthetic evaluation")
    model=json.loads(args.model.read_text());cache=build_cache(args.tts_cache)
    rng=np.random.default_rng(66006)
    chunks=[]
    for _ in range((args.seconds*RATE+N-1)//N):
        chunks.append(augment(None,rng,2) if rng.random()<.25 else mixed_negative(cache,TEST_VOICES,rng))
    stream=np.concatenate(chunks)[:args.seconds*RATE]
    pp=probabilities(stream,model)
    raw=events(pp,float(model["wake_threshold"]),model["consecutive_windows"])
    service=cooldown_events(raw)
    print("Negative stream:",args.seconds,"seconds; raw false triggers:",len(raw),"30-second service cooldown events:",len(service),flush=True)
    positive_detected=0
    for j in range(args.positive_events):
        voice=TEST_VOICES[j%len(TEST_VOICES)];phrase=POSITIVES[j%len(POSITIVES)]
        sample=augment(cache[voice,phrase],rng,0)
        pad1=pcm16(noise(rng,int(rng.integers(8000,20000)))*.005)
        pad2=pcm16(noise(rng,24000)*.005)
        seq=np.concatenate([pad1,sample,pad2])
        matches=events(probabilities(seq,model),float(model["wake_threshold"]),model["consecutive_windows"])
        # Ignore results predating the entire inserted positive event region.
        positive_detected+=any(t>=len(pad1)/RATE and t<=(len(pad1)+len(sample))/RATE+1.5 for t in matches)
    result={"schema":"phonei-kws-synthetic-stream-report-v1",
      "model_sha256":hashlib.sha256(args.model.read_bytes()).hexdigest(),"seed":66006,
      "voices":list(TEST_VOICES),"negative_stream_seconds":args.seconds,
      "negative_stream_description":"Procedural noise and held-out synthetic ordinary and near-phrase speech, including overlapping voices/TV-like mix; no real audio",
      "inference_windows":len(pp),"stride_ms":100,"consecutive_windows":model["consecutive_windows"],
      "raw_false_detection_events":len(raw),"raw_false_events_per_simulated_hour":len(raw)*3600/args.seconds,
      "service_cooldown_seconds":30,"cooldown_limited_false_events":len(service),
      "cooldown_false_events_per_simulated_hour":len(service)*3600/args.seconds,
      "positive_simulated_events":args.positive_events,"positive_detected_events":positive_detected,
      "positive_event_recall":positive_detected/args.positive_events,
      "positive_event_false_reject_rate":1-positive_detected/args.positive_events,
      "limitation":"Synthetic stream, not human/real-world FAR or device test. Event recall uses independently inserted synthetic positive clips with detector reset between events; not a continuous human-use estimate."}
    args.out.write_text(json.dumps(result,indent=2)+"\n"); print(json.dumps(result,indent=2),flush=True)


if __name__=="__main__":main()
