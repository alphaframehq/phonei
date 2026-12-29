#!/usr/bin/env python3
"""One bounded fresh-speaker experiment: auxiliary hard-negative family training,
train-only temporal augmentation and validation-stream-calibrated threshold.
V2 held-out voices are never used here. No network or ONNX execution.
"""
import argparse,base64,copy,hashlib,json,time
from pathlib import Path
import numpy as np
from scipy.io import wavfile
import torch
from torch import nn
from torch.nn import functional as F
from train import (RATE,N,POOL,CLASSES,TRAIN_VOICES,POSITIVES as FLITE_POS,NEGATIVES as FLITE_NEG,features,noise,pcm16,resample,trim,
                   normalize,evaluate,json_write)
from train_temporal import (NEURAL_TRAIN,NEURAL_VAL,voice_prompts as old_prompts,augment_fast,
                            TemporalNet,quantize,from_layers,predict,per_voice)
from synthesize_piper import (MODEL_SHA,CONFIG_SHA,RUNTIME_SHA,ORT_SHA,POSITIVES as PIPER_POS,
                              NEGATIVES as PIPER_NEG,NOVEL as PIPER_NOVEL,AMBIG as PIPER_AMBIG,sha)
from evaluate_stream import streaming_features,events,cooldown_events
from synthesize_neural import MODEL_SHA as KOKORO_SHA,VOICES_SHA as KOKORO_VOICES_SHA

OLD_TEST={"awb","af_sarah","hm_psi"}
HARD=("Phonei","Phonai","Phonau","Hey phone","Hey pony","Hey phone call","Hey funny","Hey honey","Hi Phonei",
      "foe nee","foe nigh","foe now","Hey Tony","Hey Sony","Okay Phonei","Phone now","Phone me","Hey phon")


def prior_training_cache(flite,neural):
    # Do not even open prior consumed test WAV/cache entries.
    result={}
    for voice in TRAIN_VOICES:
        for phrase in FLITE_POS+FLITE_NEG:
            path=flite/(hashlib.sha256((voice+chr(0)+phrase).encode()).hexdigest()+".npy")
            x=np.load(path,allow_pickle=False)
            if x.ndim!=1 or not len(x) or not np.isfinite(x).all():raise ValueError("Invalid prior training wave")
            result[voice,phrase]=x.astype(np.float32)
    m=json.loads((neural/"manifest.json").read_text())
    if (m["model_sha256"],m["voices_sha256"])!=(KOKORO_SHA,KOKORO_VOICES_SHA):
        raise ValueError("Prior neural provenance mismatch")
    allowed=set(NEURAL_TRAIN+NEURAL_VAL)
    for r in m["records"]:
        if r["voice"] not in allowed:continue
        f=neural/r["file"]
        if f.parent!=neural or sha(f)!=r["sha256"] or r["sample_rate"]!=24000:raise ValueError("Invalid prior neural wave")
        x=np.load(f,allow_pickle=False)
        if x.ndim!=1 or len(x)!=r["samples"] or not np.isfinite(x).all():raise ValueError("Invalid prior neural PCM")
        result[r["voice"],r["phrase"]]=trim(resample(x.astype(np.float32),2/3))
    return result


def load_piper(path, manifest_name="manifest.json"):
    path=Path(path);m=json.loads((path/manifest_name).read_text())
    if (m["model_sha256"],m["config_sha256"],m["runtime_sha256"],m["ort_linux_1_14_1_sha256"])!=(MODEL_SHA,CONFIG_SHA,RUNTIME_SHA,ORT_SHA):
        raise ValueError("Piper provenance mismatch")
    splits={k:tuple("piper-"+str(i) for i in m[k]) for k in ("train_speaker_ids","validation_speaker_ids","test_speaker_ids")}
    if [len(v) for v in splits.values()]!=[16,4,6] or len(set(sum((list(v)for v in splits.values()),[])))!=26:
        raise ValueError("Fresh disjoint predefined speaker split required")
    cache={}
    for r in m["records"]:
        f=path/r["file"]
        if f.parent!=path or r["voice"] not in splits[r["split"]] or sha(f)!=r["sha256"]:
            raise ValueError("Unexpected local waveform")
        rate,a=wavfile.read(f)
        if rate!=22050 or a.dtype!=np.int16 or a.ndim!=1 or len(a)!=r["samples"]:raise ValueError("Bad PCM")
        cache[r["voice"],r["phrase"]]=trim(resample(a.astype(np.float32)/32768,RATE/rate))
    return cache,splits,m


def prompts(cache,voice,label,novel=False):
    if not voice.startswith("piper-"):return old_prompts(cache,voice,label,False)
    options=PIPER_POS if label==0 else {**PIPER_NEG,**(PIPER_NOVEL if novel else {})}
    return tuple(p for p in options if (voice,p) in cache)


def family(label,phrase):
    if label==0:return 0
    if label==2:return 5
    if phrase in ("Phonei","Phonai","Phonau","foe nee","foe nigh","foe now","Hi Phonei","Okay Phonei","Hello Phonei"):return 1
    if phrase.lower().startswith("hey phone") or phrase=="Hey phon":return 2
    if phrase.lower().startswith(("hey","hi")):return 3
    return 4


def clean_anchor(wave,rng,label):
    # Anchor intelligible positive/hard-neighbor speech; broad original train-only
    # augmentation remains in other samples. Favor late alignment on half positive samples.
    x=wave.copy()
    if label==0 and len(x)>N-1000:x=resample(x,(N-1000)/len(x))
    if len(x)>N:
        j=int(rng.integers(0,len(x)-N+1));x=x[j:j+N]
    x=x/max(np.max(np.abs(x)),.001)*10**(rng.uniform(-18,-3)/20)
    gap=N-len(x);floor=max(0,gap-4800) if label==0 and rng.random()<.55 else 0
    off=int(rng.integers(floor,gap+1));buf=np.zeros(N,np.float32);buf[off:off+len(x)]=x
    if rng.random()<.4:buf+=noise(rng,N)*np.sqrt(np.mean(x*x))*10**(-rng.uniform(22,40)/20)
    return pcm16(buf)


def make_clip(cache,voices,rng,label,voice,phrase,training=False,novel=False):
    if label==2:return augment_fast(None,rng,2)
    wave=cache[voice,phrase]
    if training and rng.random()<.32:a=clean_anchor(wave,rng,label)
    else:a=augment_fast(wave,rng,label)
    if rng.random()<(.24 if label==0 else .4):
        other=str(rng.choice(voices));p=str(rng.choice(prompts(cache,other,1,novel)))
        bg=augment_fast(cache[other,p],rng,1).astype(np.float32)/32768;fg=a.astype(np.float32)/32768
        gain=(np.sqrt(np.mean(fg*fg))+1e-7)/(np.sqrt(np.mean(bg*bg))+1e-7)
        a=pcm16(fg+bg*gain*10**(-rng.uniform(10,28 if label==0 else 16)/20))
    return a


def dataset(cache,voices,counts,seed,training=False,novel=False):
    rng=np.random.default_rng(seed);X=np.empty((sum(counts),POOL),np.float32)
    Y=np.empty(len(X),np.int64);A=np.empty_like(Y);meta=[];golden=None;i=0
    for label,count in enumerate(counts):
        for j in range(count):
            if label==2:voice="noise";phrase="procedural"
            else:
                voice=voices[j%len(voices)];options=prompts(cache,voice,label,novel)
                if label==1 and rng.random()<.78:
                    near=[p for p in options if p in HARD or p.startswith("Hey phone") or p.startswith("Hey pony")]
                    if near:options=near
                phrase=str(rng.choice(options))
            pcm=make_clip(cache,voices,rng,label,voice,phrase,training,novel)
            X[i]=features(pcm);Y[i]=label;A[i]=family(label,phrase);meta.append((voice,phrase))
            if golden is None and label==0:golden=pcm.copy()
            i+=1
            if i%1000==0:print("Generated",i,"/",len(X),flush=True)
    ix=rng.permutation(len(Y));return X[ix],Y[ix],A[ix],[meta[j]for j in ix],golden


def negative_stream(cache,voices,seed,seconds,novel=False):
    rng=np.random.default_rng(seed);clips=[]
    for _ in range((seconds*RATE+N-1)//N):
        if rng.random()<.25:pcm=augment_fast(None,rng,2)
        else:
            v=str(rng.choice(voices));phrase=str(rng.choice(prompts(cache,v,1,novel)))
            pcm=make_clip(cache,voices,rng,1,v,phrase,False,novel)
        clips.append(pcm)
    return np.concatenate(clips)[:seconds*RATE]


class AuxTemporal(TemporalNet):
    def __init__(self):
        super().__init__();self.aux=nn.Linear(96,6)
    def embed(self,x):
        x=x.reshape(-1,37,20).transpose(1,2)
        for conv in self.convs:x=F.relu(conv(x))
        return self.dropout(torch.cat((x.mean(dim=2),x.amax(dim=2)),dim=1))
    def forward(self,x):return self.dense(self.embed(x))
    def train_pair(self,x):
        z=self.embed(x);return self.dense(z),self.aux(z)


def calibrated_threshold(probs,y,stream):
    # Any two consecutive wake-dominant windows above threshold yield a raw
    # detector event. Find a threshold above the strongest such pair,
    # based *only* on the independent validation stream. Then enforce clip FAR.
    wins=(stream[:,0]>stream[:,1])&(stream[:,0]>stream[:,2])
    pair=wins[1:]&wins[:-1]
    peak=max(0,float(np.max(np.minimum(stream[1:,0],stream[:-1,0])[pair]))) if np.any(pair) else 0
    floor=max(.5,float(np.nextafter(np.float32(peak),np.float32(1))))
    candidates=np.unique(np.r_[floor,.5,.7,.8,.9,.95,.98,.99,.995,.999,.999999,
        probs[y!=0,0],np.nextafter(probs[y!=0,0],np.float32(1))])
    result=[]
    for th in candidates:
        if not floor<=th<1:continue
        det=(probs[:,0]>=th)&(probs[:,0]>probs[:,1])&(probs[:,0]>probs[:,2])
        fa=float(np.mean(det[y!=0]));fr=float(np.mean(~det[y==0]))
        if fa<=.005:result.append((fr,fa,float(th)))
    if result:
        fr,fa,th=min(result);return fr,fa,th,len(events(stream,th,2))
    th=.999999;det=(probs[:,0]>=th)&(probs[:,0]>probs[:,1])&(probs[:,0]>probs[:,2])
    return float(np.mean(~det[y==0])),float(np.mean(det[y!=0])),th,len(events(stream,th,2))


def evaluate_positive_events(cache,voices,net,mean,std,threshold,seed,count):
    rng=np.random.default_rng(seed);counts={v:[0,0] for v in voices}
    for i in range(count):
        v=voices[i%len(voices)];p=str(rng.choice(prompts(cache,v,0,True)))
        pcm=make_clip(cache,voices,rng,0,v,p,False,True)
        pre=pcm16(noise(rng,int(rng.integers(8000,20000)))*.004)
        post=pcm16(noise(rng,24000)*.004)
        seq=np.concatenate([pre,pcm,post])
        _,prob=predict(net,normalize(streaming_features(seq),mean,std))
        matches=events(prob,threshold,2)
        hit=any(t>=len(pre)/RATE and t<=(len(pre)+len(pcm))/RATE+1.5 for t in matches)
        counts[v][0]+=1;counts[v][1]+=int(hit)
    return counts


def main():
    p=argparse.ArgumentParser();p.add_argument("--flite-cache",type=Path,required=True)
    p.add_argument("--neural-cache",type=Path,required=True);p.add_argument("--piper-cache",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True);p.add_argument("--epochs",type=int,default=25)
    p.add_argument("--threads",type=int,default=4)
    p.add_argument("--train-validation-manifest",action="store_true",help="Start from a sealed train/validation-only manifest; wait for final fresh test only after freeze")
    a=p.parse_args()
    if not 1<=a.threads<=4 or not 1<=a.epochs<=50:raise ValueError("Bounded experiment")
    torch.set_num_threads(a.threads);torch.set_num_interop_threads(1);torch.manual_seed(181018)
    start=time.time();a.out.mkdir(parents=True,exist_ok=True)
    piper,splits,manifest=load_piper(a.piper_cache,"train-validation-manifest.json" if a.train_validation_manifest else "manifest.json")
    if a.train_validation_manifest and any(r["split"]=="test_speaker_ids" for r in manifest["records"]):
        raise ValueError("Fresh test waveforms must not be read in training phase")
    prior=prior_training_cache(a.flite_cache,a.neural_cache)
    # The consumed v2 held-out identities remain excluded from every v3 split.
    trvoices=TRAIN_VOICES+NEURAL_TRAIN+splits["train_speaker_ids"]
    vvoices=NEURAL_VAL+splits["validation_speaker_ids"];tevoices=splits["test_speaker_ids"]
    allowed=set(trvoices+vvoices+tevoices)
    if allowed&OLD_TEST or set(trvoices)&set(vvoices) or set(trvoices)&set(tevoices) or set(vvoices)&set(tevoices):
        raise ValueError("Data leakage in speaker split")
    cache={k:v for k,v in {**prior,**piper}.items() if k[0] in allowed}
    print("TRAIN",len(trvoices),"VAL",len(vvoices),"FRESH TEST",len(tevoices),flush=True)
    x,y,aux,tm,_=dataset(cache,trvoices,(2400,6000,1200),191019,True)
    v,vy,_,vm,_=dataset(cache,vvoices,(400,1000,200),202020)
    mu=x.reshape(-1,20).mean(axis=0,dtype=np.float64).astype(np.float32)
    sig=np.maximum(x.reshape(-1,20).std(axis=0,dtype=np.float64),.1).astype(np.float32)
    mean=np.tile(mu,37);std=np.tile(sig,37);x=normalize(x,mean,std);v=normalize(v,mean,std)
    val_stream=normalize(streaming_features(negative_stream(cache,vvoices,212021,300)),mean,std)
    train_net=AuxTemporal();optimizer=torch.optim.AdamW(train_net.parameters(),lr=.0018,weight_decay=.0004)
    sched=torch.optim.lr_scheduler.CosineAnnealingLR(optimizer,T_max=a.epochs,eta_min=.0003)
    rng=np.random.default_rng(222022);best=None;history=[]
    for epoch in range(1,a.epochs+1):
        train_net.train();order=rng.permutation(len(y));losses=[]
        for i in range(0,len(order),128):
            ids=order[i:i+128];xx=torch.from_numpy(x[ids].copy());yy=torch.from_numpy(y[ids]);zz=torch.from_numpy(aux[ids])
            b=xx.reshape(-1,37,20)
            if rng.random()<.4:
                j=int(rng.integers(0,19));b[:,:,j:j+1]=0
            if rng.random()<.35:
                j=int(rng.integers(0,35));b[:,j:j+2,:]=0
            main,side=train_net.train_pair(xx)
            loss=F.cross_entropy(main,yy)+.30*F.cross_entropy(side,zz)
            optimizer.zero_grad();loss.backward();torch.nn.utils.clip_grad_norm_(train_net.parameters(),5)
            optimizer.step();losses.append(float(loss.detach()))
        sched.step();quant,layers=quantize(train_net)
        _,vp=predict(quant,v);_,sp=predict(quant,val_stream)
        fr,fa,th,false_events=calibrated_threshold(vp,vy,sp)
        row={"epoch":epoch,"loss":float(np.mean(losses)),"val_frr":fr,"val_clip_far":fa,
             "val_raw_false_events_300s":false_events,"threshold":th}
        # Prioritize raw stream safety, then false reject at predeclared clip FAR.
        score=(false_events,fa>.005,fr,fa)
        if best is None or score<best[0]:best=(score,layers,th,epoch)
        history.append(row);print(json.dumps(row),flush=True)
    _,layers,threshold,epoch=best
    quant=from_layers(layers)
    # Fresh test is generated and evaluated only AFTER epoch/threshold freeze.
    print("Frozen epoch",epoch,"threshold",threshold,"building fresh test",flush=True)
    if a.train_validation_manifest:
        deadline=time.monotonic()+1200
        while True:
            try:
                json.loads((a.piper_cache/"manifest.json").read_text())
                break
            except (OSError,json.JSONDecodeError):
                if time.monotonic()>=deadline:raise RuntimeError("Fresh test synthesis not completed within bounded wait; no evaluation claim")
                time.sleep(5)
        full,full_splits,full_manifest=load_piper(a.piper_cache)
        if full_splits!=splits:raise ValueError("Presealed split changed")
        cache.update({key:wave for key,wave in full.items() if key[0] in tevoices})
        piper=full
    te,ty,_,tem,golden=dataset(cache,tevoices,(600,1500,300),232023,False,True)
    te=normalize(te,mean,std)
    _,vp=predict(quant,v);_,sp=predict(quant,val_stream);_,tp=predict(quant,te)
    val=evaluate(vp,vy,threshold,vm);test=evaluate(tp,ty,threshold,tem)
    per={}
    for voice in tevoices:
        ids=np.asarray([v==voice for v,_ in tem])
        per[voice]=evaluate(tp[ids],ty[ids],threshold,[m for m,k in zip(tem,ids)if k])
    # Independent 600-second test stream and reset-separated positive events.
    test_stream=negative_stream(cache,tevoices,242024,600,True)
    _,ts=predict(quant,normalize(streaming_features(test_stream),mean,std))
    raw=events(ts,threshold,2);cool=cooldown_events(raw)
    positives=evaluate_positive_events(cache,tevoices,quant,mean,std,threshold,252025,180)
    total=sum(v[0]for v in positives.values());hits=sum(v[1]for v in positives.values())
    gate=bool(len(events(sp,threshold,2))==0 and val["false_accept_rate_per_negative_clip"]<=.005 and
              test["false_reject_rate_per_positive_clip"]<=.10 and
              test["false_accept_rate_per_negative_clip"]<=.001 and len(raw)==0 and hits/total>=.90)
    model={"schema":"phonei-kws-temporal-v2","sample_rate":RATE,"window_samples":N,
      "frame_samples":400,"hop_samples":160,"fft":512,"frames":148,"mel_bands":40,
      "mel_low_hz":125,"mel_high_hz":7500,"log_epsilon":1e-10,"pool_time":4,"pool_frequency":2,
      "input_features":740,"classes":CLASSES,"mean":[float(i)for i in mean],"std":[float(i)for i in std],
      "normalize_clip":8,"pooling":"global_mean_max","layers":layers,"wake_threshold":threshold,
      "consecutive_windows":2,"synthetic_gate_passed":gate,"default_enabled":False}
    fn=a.out/"hey-phonei-v3.json";json_write(fn,model);h=sha(fn)
    f=features(golden);gl,gp=predict(quant,normalize(f[None,:],mean,std))
    json_write(a.out/"golden.json",{"schema":"phonei-kws-golden-v1","source":"fresh held-out Piper synthetic wake",
       "pcm16le_base64":base64.b64encode(golden.astype("<i2").tobytes()).decode(),
       "pooled_f32le_base64":base64.b64encode(f.astype("<f4").tobytes()).decode(),
       "logits":[float(i)for i in gl[0]],"probabilities":[float(i)for i in gp[0]]})
    stream={"schema":"phonei-kws-piper-stream-gate-v3","model_sha256":h,"seed_negative":242024,"seed_positive":252025,
      "negative_seconds":600,"windows":len(ts),"stride_ms":100,"consecutive_windows":2,
      "raw_false_detection_events":len(raw),"raw_false_events_per_simulated_hour":len(raw)*6,
      "cooldown_30s_false_events":len(cool),"cooldown_false_events_per_simulated_hour":len(cool)*6,
      "positive_events":total,"detected_events":hits,"event_recall":hits/total,
      "positives_by_voice":{v:{"events":c[0],"detected":c[1],"recall":c[1]/c[0]}for v,c in positives.items()},
      "synthetic_gate_passed":gate}
    json_write(a.out/"stream-evaluation.json",stream)
    ambiguity=[];arng=np.random.default_rng(262026)
    for voice in tevoices:
        xx=np.stack([features(augment_fast(cache[voice,"Hey phony"],arng,0))for _ in range(40)])
        _,pp=predict(quant,normalize(xx,mean,std))
        ambiguity.append({"voice":voice,"count":len(xx),"triggered":int(np.sum(pp[:,0]>=threshold)),
                          "phrase":"Hey phony"})
    report={"schema":"phonei-kws-fresh-piper-evaluation-v3","model_sha256":h,"model_bytes":fn.stat().st_size,
      "train_voices":list(trvoices),"validation_voices":list(vvoices),"fresh_test_voices":list(tevoices),
      "previous_test_voices_excluded":sorted(OLD_TEST),"train_counts":{"wake":2400,"unknown":6000,"silence":1200},
      "validation":val,"validation_stream_raw_false_events_300s":len(events(sp,threshold,2)),
      "fresh_heldout_test":test,"fresh_heldout_by_voice":per,"ambiguity_probe":ambiguity,
      "selected_epoch":epoch,"epochs":a.epochs,"history":history,"model_training":"Auxiliary 6-family head train-only, removed from portable v2 inference",
      "threshold_selection":"validation distinct speakers only, 0 raw false triggers/300s and clip FAR<=0.5%; minimize FRR, fail closed if infeasible",
      "synthetic_gate_passed":gate,"gate_criteria":"fresh clip FRR<=10%, FAR<=0.1%, zero raw false events per 600s synthetic stream and event recall>=90%; never production authorization",
      "research_99_percent_target_met":bool(test["false_reject_rate_per_positive_clip"]<=.01 and test["false_accept_rate_per_negative_clip"]<=.01 and len(raw)==0 and hits/total>=.99),
      "duration_seconds":round(time.time()-start,2),"piper_distinct_source_waveforms":len(piper),
      "limitations":["Fresh stock Piper preset IDs held out; entirely synthetic corpus, no real speech/device/battery evidence",
        "Synthetic 600 seconds cannot bound rare real-world false triggers; repeated/quoted acoustic wake has ambiguous social intent",
        "No cloud provider calls or ONNX execution in training; prior v2 test voices excluded"]}
    json_write(a.out/"evaluation.json",report)
    print(json.dumps({"model_sha256":h,"bytes":report["model_bytes"],"heldout":test,"stream":stream,"gate":gate,
                      "duration_seconds":report["duration_seconds"]},indent=2),flush=True)


if __name__=="__main__":main()
