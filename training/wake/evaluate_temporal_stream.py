#!/usr/bin/env python3
"""Independent synthetic streaming evaluation for temporal v2; identical Java cadence."""
import argparse
import json
from pathlib import Path
import numpy as np
import torch
from train import RATE,N,POOL,normalize,noise,pcm16,build_cache
from train_temporal import load_neural,voice_prompts,NEURAL_TEST,TEST_VOICES,augment_fast,from_layers,predict
from evaluate_stream import streaming_features,events,cooldown_events
from synthesize_neural import sha


def probabilities(pcm,model,net):
    x=streaming_features(pcm)
    if not len(x):return np.empty((0,3),np.float32)
    return predict(net,normalize(x,np.asarray(model["mean"],np.float32),np.asarray(model["std"],np.float32)))[1]


def negative(cache,voices,rng):
    voice=str(rng.choice(voices));phrase=str(rng.choice(voice_prompts(cache,voice,1,True)))
    a=augment_fast(cache[voice,phrase],rng,1).astype(np.float32)/32768
    if rng.random()<.40:
        voice2=str(rng.choice(voices));phrase2=str(rng.choice(voice_prompts(cache,voice2,1,True)))
        b=augment_fast(cache[voice2,phrase2],rng,1).astype(np.float32)/32768
        a+=b*(np.sqrt(np.mean(a*a))+1e-6)/(np.sqrt(np.mean(b*b))+1e-6)*rng.uniform(.15,.75)
    return pcm16(a)


def main():
    p=argparse.ArgumentParser()
    p.add_argument("--model",type=Path,required=True);p.add_argument("--flite-cache",type=Path,required=True)
    p.add_argument("--neural-cache",type=Path,required=True);p.add_argument("--out",type=Path,required=True)
    p.add_argument("--seconds",type=int,default=600);p.add_argument("--positive-events",type=int,default=180)
    a=p.parse_args()
    if not 60<=a.seconds<=3600 or not 10<=a.positive_events<=1000:raise ValueError("Bounded evaluation")
    torch.set_num_threads(3);torch.set_num_interop_threads(1)
    m=json.loads(a.model.read_text());net=from_layers(m["layers"])
    neural,_=load_neural(a.neural_cache);cache={**build_cache(a.flite_cache),**neural}
    voices=TEST_VOICES+NEURAL_TEST
    rng=np.random.default_rng(141014)
    chunks=[]
    for _ in range((a.seconds*RATE+N-1)//N):
        chunks.append(augment_fast(None,rng,2) if rng.random()<.25 else negative(cache,voices,rng))
    pcm=np.concatenate(chunks)[:a.seconds*RATE]
    prob=probabilities(pcm,m,net)
    raw=events(prob,float(m["wake_threshold"]),m["consecutive_windows"]);service=cooldown_events(raw)
    print("Raw negative events",len(raw),"cooldown",len(service),"on",a.seconds,"simulated seconds",flush=True)
    pos={v:[0,0] for v in voices}
    for n in range(a.positive_events):
        voice=voices[n%len(voices)];phrase=str(rng.choice(voice_prompts(cache,voice,0,True)))
        audio=augment_fast(cache[voice,phrase],rng,0)
        # A quiet independent synthetic backdrop across the positive event.
        if rng.random()<.25:
            other=negative(cache,voices,rng).astype(np.float32)/32768
            fg=audio.astype(np.float32)/32768
            audio=pcm16(fg+other*0.12)
        pre=pcm16(noise(rng,int(rng.integers(8000,20000)))*.004)
        post=pcm16(noise(rng,24000)*.004)
        seq=np.concatenate([pre,audio,post])
        matches=events(probabilities(seq,m,net),float(m["wake_threshold"]),m["consecutive_windows"])
        hit=any(t>=len(pre)/RATE and t<=(len(pre)+len(audio))/RATE+1.5 for t in matches)
        pos[voice][0]+=1;pos[voice][1]+=int(hit)
    total=sum(v[0] for v in pos.values());hits=sum(v[1] for v in pos.values())
    report={"schema":"phonei-kws-temporal-stream-v2","model_sha256":sha(a.model),"seed":141014,
      "held_out_voices":list(voices),"negative_stream_seconds":a.seconds,"inference_windows":len(prob),
      "stride_ms":100,"consecutive_windows":m["consecutive_windows"],"raw_false_detection_events":len(raw),
      "raw_false_events_per_simulated_hour":len(raw)*3600/a.seconds,"service_cooldown_seconds":30,
      "cooldown_limited_false_events":len(service),"cooldown_false_events_per_simulated_hour":len(service)*3600/a.seconds,
      "positive_simulated_events":total,"positive_detected_events":hits,"positive_event_recall":hits/total,
      "positive_by_voice":{k:{"events":v[0],"detected":v[1],"recall":v[1]/max(1,v[0])}for k,v in pos.items()},
      "research_99_percent_target_met":bool(hits/total>=.99 and len(raw)==0),
      "limitation":"Synthetic model-independent seed, held-out voice mixes/noise only; raw event metrics are not real-world FAR. Cooldown does not fix detector quality. Positive events have independent detector resets, not a physical device test."}
    a.out.write_text(json.dumps(report,indent=2)+"\n");print(json.dumps(report,indent=2),flush=True)


if __name__=="__main__":main()
