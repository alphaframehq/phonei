#!/usr/bin/env python3
"""Research-only frozen speech-encoder personal wake verifier.
No user audio, network inference, biometric authentication, or Android activation.
"""
import os
# Set BEFORE importing transformers/huggingface_hub. We never fetch in this process.
os.environ.update(HF_HUB_OFFLINE="1",TRANSFORMERS_OFFLINE="1",HF_HUB_DISABLE_TELEMETRY="1",
                  DO_NOT_TRACK="1",TOKENIZERS_PARALLELISM="false")
import argparse,base64,copy,hashlib,io,json,math,resource,time
from pathlib import Path
import numpy as np
import torch
from torch import nn
from scipy.io import wavfile
from scipy import signal
from transformers import HubertModel
from train import noise,resample,trim,stretch_ola,pcm16
from synthesize_piper import MODEL_SHA,CONFIG_SHA,RUNTIME_SHA,ORT_SHA,sha

WEIGHTS_SHA="77ad8f985c97750d8d27d6950c917800d80732a141370bf316058bded71a6cbe"
MODEL_CONFIG_SHA="0427043d1c4c8d58298d2050420a0c2ce85c8b92ec3865eaecc62c3fc5a97006"
PREPROC_SHA="7a8f0fc8ee1272ed28a8b468e183c56a19329a92babd3ca8d4d21ae02ba511cd"
RATE=16000;FRAME=320;STEPS=24;BANDS=10;TIME_STEPS=32
FREQ=np.asarray([180,300,450,650,900,1200,1550,1950,2450,3150])
WINDOW=np.hanning(FRAME)
DFT=np.exp(-2j*np.pi*FREQ[:,None]*np.arange(FRAME)[None,:]/RATE)*WINDOW


def rms(frame):
    return math.sqrt(float(np.mean(frame.astype(np.float64)**2)))


def legacy_encode(pcm):
    """Mathematical port of current Java WakeFeatures fixed Goertzel template."""
    frames=len(pcm)//FRAME
    if not 18<=frames<=150:return None
    chunks=pcm[:frames*FRAME].reshape(frames,FRAME)
    energy=np.sqrt(np.mean(chunks.astype(np.float64)**2,axis=1))
    peak=float(np.max(energy))
    if peak<230:return None
    valid=np.flatnonzero(energy>=max(100,peak*.08))
    if not len(valid):return None
    start,end=int(valid[0]),int(valid[-1])
    if not 16<=end-start<=125:return None
    idx=start+np.floor((end-start)*np.arange(STEPS)/(STEPS-1)+.5).astype(int)
    spec=np.log1p(np.abs(chunks[idx].astype(np.float64)@DFT.T)**2)
    spec-=spec.mean(axis=1,keepdims=True)
    spec/=np.sqrt(np.maximum(1,np.sum(spec*spec,axis=1,keepdims=True)))
    f=np.r_[np.float32(end-start+1)*np.float32(.02),spec.reshape(-1)].astype(np.float32)
    return f,pcm[start*FRAME:(end+1)*FRAME].copy()


def legacy_distance(a,b):
    ratio=float(max(a[0],b[0])/min(a[0],b[0]))
    if ratio>1.6:return math.inf
    return float(np.sum((a[1:].astype(np.float64)-b[1:].astype(np.float64))**2)/STEPS+.25*abs(math.log(ratio)))


def segment(pcm):
    """Offline reproduction of the existing bounded 20 ms VAD nomination policy.
    Delivers bounded original candidate PCM transiently for research verifier only."""
    used=[];voiced=0;silent=0;dropping=False;noise_floor=85.;out=[]
    for offset in range(0,len(pcm)-FRAME+1,FRAME):
        frame=pcm[offset:offset+FRAME];energy=rms(frame)
        speaking=energy>max(180,noise_floor*3);gap=0 if speaking else silent+1
        if dropping:
            dropping=gap<14;silent=gap if dropping else 0;continue
        if not used and not speaking:
            noise_floor=min(450,noise_floor*.94+energy*.06);continue
        if len(used)==145:
            used=[];voiced=0;dropping=gap<14;silent=gap if dropping else 0;continue
        used.append(frame)
        if speaking:voiced+=1
        silent=gap
        if silent<14:continue
        if voiced>=12:
            encoded=legacy_encode(np.concatenate(used))
            if encoded is not None:out.append((float((offset+FRAME)/RATE),encoded[0],encoded[1]))
        used=[];voiced=silent=0
    return out


def unit(x):
    return x/np.maximum(np.linalg.norm(x,axis=-1,keepdims=True),1e-8)


def time_features(matrix):
    # Deterministic time interpolation; retain sequence for bounded DTW.
    old=np.linspace(0,1,len(matrix));new=np.linspace(0,1,TIME_STEPS)
    pos=np.minimum(np.searchsorted(old,new),len(old)-1)
    left=np.maximum(pos-1,0);frac=np.zeros(len(new),np.float32)
    non=pos!=left
    frac[non]=(new[non]-old[left[non]])/(old[pos[non]]-old[left[non]])
    x=matrix[left]*(1-frac[:,None])+matrix[pos]*frac[:,None]
    return unit(x-x.mean(axis=1,keepdims=True)).astype(np.float32)


def dtw(a,b):
    # Cosine cost, fixed 32 frames, Sakoe-Chiba radius 5. Nominal-length
    # normalization penalizes excessive repeats rather than hiding insertions.
    costs=np.maximum(0,1-a@b.T).astype(np.float32)
    order=np.full((TIME_STEPS+1,TIME_STEPS+1),np.inf,dtype=np.float32);order[0,0]=0
    for i in range(1,TIME_STEPS+1):
        for j in range(max(1,i-5),min(TIME_STEPS,i+5)+1):
            order[i,j]=costs[i-1,j-1]+min(order[i-1,j],order[i,j-1],order[i-1,j-1])
    return float(order[-1,-1]/TIME_STEPS)


class Encoder:
    def __init__(self,path):
        path=Path(path)
        for f,h in (("model.safetensors",WEIGHTS_SHA),("config.json",MODEL_CONFIG_SHA),("preprocessor_config.json",PREPROC_SHA)):
            if sha(path/f)!=h:raise ValueError("Pinned pretrained source mismatch")
        config=json.loads((path/"preprocessor_config.json").read_text())
        if config["sampling_rate"]!=16000 or config["do_normalize"] is not False:
            raise ValueError("Pretrained input normalization mismatch")
        start=time.perf_counter()
        self.model=HubertModel.from_pretrained(str(path),use_safetensors=True,local_files_only=True,trust_remote_code=False).eval()
        for p in self.model.parameters():p.requires_grad_(False)
        self.load_seconds=time.perf_counter()-start
        self.conv=None;self.latencies={"conv":[],"full":[]}
        self.model.feature_extractor.register_forward_hook(lambda m,i,o:setattr(self,"conv",o.detach()))
    @torch.inference_mode()
    def encode(self,pcm,branch="both"):
        if not RATE*.3<=len(pcm)<=RATE*2.6:raise ValueError("Bounded candidate PCM")
        inp=torch.from_numpy(pcm.astype(np.float32)/32768)[None,:]
        t=time.perf_counter()
        if branch=="conv":
            self.model.feature_extractor(inp)
            full=None;self.latencies["conv"].append(time.perf_counter()-t)
        else:
            full=self.model(inp).last_hidden_state[0].detach().numpy()
            self.latencies["full"].append(time.perf_counter()-t)
        conv=self.conv[0].transpose(0,1).numpy()
        if len(conv)<5 or not np.isfinite(conv).all():raise ValueError("Encoder output")
        # This is a timbre/content-correlated heuristic, NOT a verified identity
        # embedding or biometric authentication. It can accept replay.
        speaker=unit(np.r_[conv.mean(axis=0),conv.std(axis=0)][None,:])[0].astype(np.float32)
        result={"conv":time_features(conv),"speaker":speaker}
        if full is not None:
            if not np.isfinite(full).all():raise ValueError("Encoder output")
            result["full"]=time_features(full)
        return result
    def parameter_metrics(self):
        def count(m):return sum(p.numel()for p in m.parameters())
        def size(m):return sum(p.numel()*p.element_size()for p in m.parameters())
        return {"full_parameters":count(self.model),"full_fp32_parameter_bytes":size(self.model),
                "conv_parameters":count(self.model.feature_extractor),"conv_fp32_parameter_bytes":size(self.model.feature_extractor),
                "load_seconds":self.load_seconds}


def make_candidate(raw,encoder,branch):
    t,legacy,pcm=raw;res=encoder.encode(pcm,branch);res["legacy"]=legacy;res["duration"]=float(legacy[0]);res["t"]=t
    return res


def speaker_dist(a,b):
    return float(max(0,1-np.dot(a["speaker"],b["speaker"])))


def content_dist(a,b,branch):
    ratio=max(a["duration"],b["duration"])/min(a["duration"],b["duration"])
    if ratio>1.6:return math.inf
    return dtw(a[branch],b[branch])+.15*abs(math.log(ratio))


def enrollment(templates,branch):
    if len(templates)!=3:return None
    pairs=[(0,1),(0,2),(1,2)]
    bounds={k:max(content_dist(templates[i],templates[j],k) for i,j in pairs) for k in ("conv","full") if k in templates[0]}
    bounds["speaker"]=max(speaker_dist(templates[i],templates[j])for i,j in pairs)
    bounds["legacy_valid"]=all(legacy_distance(templates[i]["legacy"],templates[j]["legacy"])<=.48 for i,j in pairs)
    bounds["templates"]=templates
    return bounds


def score(c,enrolled):
    if enrolled is None:return {"t":c["t"],"legacy":False,"speaker":math.inf,"conv":math.inf,"full":math.inf}
    templates=enrolled["templates"]
    ds=sorted(legacy_distance(c["legacy"],q["legacy"])for q in templates)
    res={"t":c["t"],"legacy":enrolled["legacy_valid"] and ds[0]<.22 and ds[1]<.34,
         "speaker":sorted(speaker_dist(c,q)for q in templates)[1]}
    for k in ("conv","full"):
        res[k]=sorted(content_dist(c,q,k)for q in templates)[1] if k in c and k in templates[0] else math.inf
    return res


def synth_record(root,source,group):
    m=source
    if (m["model_sha256"],m["config_sha256"],m["piper_runtime_sha256"],m["linux_ort_1_14_1_sha256"])!=(MODEL_SHA,CONFIG_SHA,RUNTIME_SHA,ORT_SHA):
        raise ValueError("Piper provenance mismatch")
    out={}
    selected=set(m[group])
    for r in m["records"]:
        if r["group"]!=group:continue
        if r["speaker_id"] not in selected:raise ValueError("Wrong split")
        path=root/r["file"]
        if path.parent!=root or sha(path)!=r["sha256"]:raise ValueError("Waveform integrity mismatch")
        sr,w=wavfile.read(path)
        if sr!=22050 or w.ndim!=1 or w.dtype!=np.int16 or len(w)!=r["samples"]:raise ValueError("Invalid source PCM")
        x=trim(signal.resample_poly(w.astype(np.float32)/32768,320,441).astype(np.float32))
        out.setdefault(r["speaker_id"],[]).append((r,x))
    return out


def choose_records(items,role):return [(r,w)for r,w in items if r["role"]==role]


def render(wave,rng,style="probe",overlay=None):
    """New synthetic condition: no user recording. Real VAD includes quiet gap."""
    x=wave.copy()
    if style!="enroll":
        pitch=float(rng.uniform(.86,1.15));speed=float(rng.uniform(.82,1.23))
        x=resample(x,1/pitch)
        if rng.random()<.4:x=stretch_ola(x,pitch/speed)
    gain=float(10**(rng.uniform(-11,-5)/20 if style=="enroll" else rng.uniform(-22,-4)/20))
    x=x/max(np.max(np.abs(x)),.001)*gain
    if style!="enroll" and rng.random()<.5:
        out=np.pad(x,(0,1200))
        for _ in range(int(rng.integers(1,3))):
            d=int(rng.integers(80,1200));out[d:d+len(x)]+=x*rng.uniform(.05,.18)
        x=out
    if overlay is not None:
        other=resample(overlay,rng.uniform(.88,1.12))
        other=other/max(float(np.max(np.abs(other))),.001)*gain*rng.uniform(.08,.35)
        off=int(rng.integers(0,max(1,len(x)//3)))
        both=np.zeros(max(len(x),len(other)+off),np.float32)
        both[:len(x)]+=x;both[off:off+len(other)]+=other;x=both
    if style!="enroll" and rng.random()<.8:
        x=x+noise(rng,len(x))*float(np.sqrt(np.mean(x*x)))*10**(-rng.uniform(9,34)/20)
    left=int(rng.integers(4000,8000));right=int(rng.integers(5600,10400))
    return pcm16(np.concatenate((noise(rng,left)*.0007,x,noise(rng,right)*.0007)))


def analyze(pcm,encoder,enrolled,branch):
    return [score(make_candidate(c,encoder,branch),enrolled) for c in segment(pcm)]


def enroll_group(cache,encoder,branch,seed):
    rng=np.random.default_rng(seed);enrolled={}
    for sid,items in cache.items():
        templates=[]
        for _,w in choose_records(items,"enroll"):
            pieces=segment(render(w,rng,"enroll"))
            if pieces:templates.append(make_candidate(pieces[0],encoder,branch))
        enrolled[sid]=enrollment(templates,branch)
    return enrolled


def clip_group(cache,encoder,enrolled,branch,seed,diagnostics=False):
    rng=np.random.default_rng(seed);rows=[]
    for sid,items in cache.items():
        for label,role,reps in ((True,"positive",5),(False,"hard_negative",3)):
            for rec,w in choose_records(items,role):
                for _ in range(reps):
                    rows.append({"sid":sid,"label":label,"kind":role,"probe":rec["probe"],
                        "scores":analyze(render(w,rng),encoder,enrolled[sid],branch)})
        for other,data in cache.items():
            if other==sid:continue
            for rec,w in choose_records(data,"positive"):
                for _ in range(2):
                    rows.append({"sid":sid,"label":False,"kind":"other_preset_exact_phrase","probe":rec["probe"],
                        "scores":analyze(render(w,rng),encoder,enrolled[sid],branch)})
        for _ in range(6):
            pcm=pcm16(noise(rng,RATE*2)*10**(rng.uniform(-55,-14)/20))
            rows.append({"sid":sid,"label":False,"kind":"procedural_noise","probe":"noise",
                "scores":analyze(pcm,encoder,enrolled[sid],branch)})
        if diagnostics:
            for role in ("alternative_pronunciation","acoustic_ambiguity","context_ambiguity","enroll"):
                for rec,w in choose_records(items,role):
                    for _ in range(4):
                        rows.append({"sid":sid,"label":None,"kind":role if role!="enroll" else "replay_enrollment",
                          "probe":rec["probe"],"scores":analyze(render(w,rng,"enroll" if role=="enroll" else "probe"),
                                  encoder,enrolled[sid],branch)})
    return rows


def stream_group(cache,encoder,enrolled,branch,seed,seconds):
    rng=np.random.default_rng(seed);out=[];voices=list(cache)
    total=0
    for i,sid in enumerate(voices):
        n=(seconds//len(voices)+(i<seconds%len(voices)))*RATE;parts=[];size=0
        own=choose_records(cache[sid],"hard_negative")
        other=[w for key,data in cache.items() if key!=sid for _,w in choose_records(data,"positive")]
        distract=[w for items in cache.values() for _,w in choose_records(items,"hard_negative")]
        while size<n:
            choice=rng.random()
            if choice<.16:part=pcm16(noise(rng,int(rng.integers(8000,24000)))*.002)
            else:
                w=own[int(rng.integers(0,len(own)))][1] if choice<.68 else other[int(rng.integers(0,len(other)))]
                overlay=distract[int(rng.integers(0,len(distract)))] if rng.random()<.33 else None
                part=render(w,rng,overlay=overlay)
            parts.append(part);size+=len(part)
        pcm=np.concatenate(parts)[:n]
        scores=analyze(pcm,encoder,enrolled[sid],branch)
        out.append({"sid":sid,"seconds":n/RATE,"scores":scores})
        total+=len(scores);print("Stream person",sid,"seconds",n/RATE,"VAD candidates",len(scores),flush=True)
    return out


def enroll_allowed(e,choice):
    if e is None:return False
    if choice["nomination"]=="legacy" and not e["legacy_valid"]:return False
    return e[choice["branch"]]<=choice["content_threshold"] and e["speaker"]<=choice["speaker_threshold"]


def accepted(score,choice,e):
    return enroll_allowed(e,choice) and (choice["nomination"]!="legacy" or score["legacy"]) and (
        score[choice["branch"]]<=choice["content_threshold"] and score["speaker"]<=choice["speaker_threshold"])


def legacy_accept(sc,e):return bool(e is not None and e["legacy_valid"] and sc["legacy"])


def clip_result(rows,enrolled,choice=None,filter_diag=False):
    totals={"positive":0,"negative":0,"hits":0,"false_accepts":0};kinds={}
    for r in rows:
        if r["label"] is None and not filter_diag:continue
        if r["label"] is not None and filter_diag:continue
        e=enrolled[r["sid"]];det=any(accepted(sc,choice,e) if choice is not None else legacy_accept(sc,e) for sc in r["scores"])
        k=kinds.setdefault(r["kind"],{"count":0,"detected":0});k["count"]+=1;k["detected"]+=int(det)
        if r["label"] is True:totals["positive"]+=1;totals["hits"]+=int(det)
        elif r["label"] is False:totals["negative"]+=1;totals["false_accepts"]+=int(det)
    if filter_diag:return kinds
    totals["false_rejects"]=totals["positive"]-totals["hits"]
    totals["frr"]=totals["false_rejects"]/max(1,totals["positive"])
    totals["far"]=totals["false_accepts"]/max(1,totals["negative"])
    totals["by_category"]=kinds
    return totals


def stream_result(stream,enrolled,choice=None):
    raw=cool=0;seconds=0;by={}
    for r in stream:
        e=enrolled[r["sid"]]
        events=[sc["t"] for sc in r["scores"] if accepted(sc,choice,e)] if choice is not None else [sc["t"]for sc in r["scores"]if legacy_accept(sc,e)]
        kept=[]
        for t in events:
            if not kept or t-kept[-1]>=30:kept.append(t)
        raw+=len(events);cool+=len(kept);seconds+=r["seconds"]
        by[str(r["sid"])]={"seconds":r["seconds"],"vad_candidates":len(r["scores"]),"raw_false_events":len(events),"cooldown_events":len(kept)}
    return {"seconds":seconds,"raw_false_events":raw,"raw_false_events_per_simulated_hour":raw*3600/seconds,
            "cooldown_30s_false_events":cool,"cooldown_false_events_per_simulated_hour":cool*3600/seconds,"by_person":by}


def grid(values):
    finite=np.asarray([v for v in values if np.isfinite(v)])
    return np.unique(np.r_[0.,np.quantile(finite,np.linspace(0,1,32))]) if len(finite) else np.asarray([0.])


def packed(rows,enrolled,branch,legacy_only):
    dic=[]
    for idx,r in enumerate(rows):
        e=enrolled[r["sid"]]
        if e is None:continue
        for sc in r["scores"]:
            if legacy_only and not sc["legacy"]:continue
            dic.append((idx,max(sc[branch],e[branch]),max(sc["speaker"],e["speaker"])))
    if not dic:return np.zeros(0,dtype=int),np.zeros(0),np.zeros(0)
    a=np.asarray(dic);return a[:,0].astype(int),a[:,1],a[:,2]


def calibrate(dev_rows,dev_stream,enrolled):
    labels=np.asarray([r["label"] for r in dev_rows],bool)
    flat=[{"sid":r["sid"],"scores":r["scores"]}for r in dev_stream]
    choices=[]
    for branch in ("conv","full"):
        for stage in ("vad","legacy"):
            ci,cd,sd=packed(dev_rows,enrolled,branch,stage=="legacy")
            _,cs,ss=packed(flat,enrolled,branch,stage=="legacy")
            best=None
            for tc in grid(cd):
                for ts in grid(sd):
                    if np.any((cs<=tc)&(ss<=ts)):continue # zero raw val stream false events
                    det=np.zeros(len(labels),bool)
                    det[ci[(cd<=tc)&(sd<=ts)]]=True
                    far=float(np.mean(det[~labels]));rec=float(np.mean(det[labels]))
                    if far>.005:continue
                    # Maximize recall, then lower false accepts, then tighter threshold.
                    metric=(-rec,far,float(tc)+float(ts))
                    result={"branch":branch,"nomination":stage,"content_threshold":float(tc),"speaker_threshold":float(ts)}
                    if best is None or metric<best[0]:best=(metric,result)
            if best is None:best=((0.,0.,0.),{"branch":branch,"nomination":stage,"content_threshold":0.,"speaker_threshold":0.})
            ch=best[1];ch["development_clip"]=clip_result(dev_rows,enrolled,ch)
            ch["development_stream"]=stream_result(dev_stream,enrolled,ch)
            ch["development_enrollment_valid"]=sum(enroll_allowed(e,ch)for e in enrolled.values())
            choices.append(ch)
    # Dev-only choice, prefer smaller frozen conv encoder in recall tie, require zero validation stream events.
    chosen=min(choices,key=lambda c:(c["development_stream"]["raw_false_events"],c["development_clip"]["far"]>.005,
                                    c["development_clip"]["frr"],c["development_clip"]["far"],c["branch"]!="conv"))
    return chosen,choices


def event_group(cache,encoder,enrolled,choice,seed):
    rng=np.random.default_rng(seed);rows=[]
    for sid,items in cache.items():
        pos=choose_records(items,"positive")
        for n in range(30):
            rec,w=pos[n%len(pos)]
            distract=[q for v,c in cache.items()for _,q in choose_records(c,"hard_negative")]
            overlay=distract[int(rng.integers(0,len(distract)))] if rng.random()<.25 else None
            rows.append({"sid":sid,"label":True,"kind":"positive_event","probe":rec["probe"],
                         "scores":analyze(render(w,rng,overlay=overlay),encoder,enrolled[sid],choice["branch"])})
    return rows


def benchmark(encoder,pcm):
    x=torch.from_numpy(pcm.astype(np.float32)/32768)[None,:]
    times={"conv":[],"full":[]}
    with torch.inference_mode():
        for mode in times:
            for _ in range(6):
                t=time.perf_counter()
                if mode=="conv":encoder.model.feature_extractor(x)
                else:encoder.model(x).last_hidden_state
                times[mode].append(time.perf_counter()-t)
    result={k:{"median_seconds":float(np.median(v[1:])),"p95_seconds":float(np.quantile(v[1:],.95))}for k,v in times.items()}
    result.update(encoder.parameter_metrics());result["input_seconds"]=len(pcm)/RATE
    # In-memory dynamic Linear quantization feasibility on a DEVELOPMENT sample only.
    # Not used for any calibration or fresh test.
    try:
        with torch.inference_mode():
            reference=encoder.model(x).last_hidden_state
        q=torch.ao.quantization.quantize_dynamic(copy.deepcopy(encoder.model),{nn.Linear},dtype=torch.qint8).eval()
        t0=[];out=None
        with torch.inference_mode():
            for _ in range(4):
                t=time.perf_counter();out=q(x).last_hidden_state;t0.append(time.perf_counter()-t)
        sim=torch.nn.functional.cosine_similarity(reference,out,dim=-1).mean()
        a=io.BytesIO();torch.save(q.state_dict(),a)
        result["linear_int8_local_probe"]={"in_memory_state_dict_bytes":len(a.getvalue()),
            "median_seconds":float(np.median(t0[1:])),"mean_frame_cosine_vs_fp32":float(sim),
            "not_used_for_gate":True}
    except Exception as e:
        result["linear_int8_local_probe"]={"not_measured":type(e).__name__,"not_used_for_gate":True}
    return result


def main():
    p=argparse.ArgumentParser()
    p.add_argument("--model",type=Path,required=True);p.add_argument("--cache",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True);p.add_argument("--threads",type=int,default=2)
    a=p.parse_args()
    if not 1<=a.threads<=4:raise ValueError("Bounded CPU inference")
    torch.set_num_threads(a.threads);torch.set_num_interop_threads(1)
    start=time.time();a.out.mkdir(parents=True,exist_ok=True)
    manifest=json.loads((a.cache/"manifest.json").read_text());dev_ids=set(manifest["development_speakers"]);test_ids=set(manifest["fresh_test_speakers"])
    if len(dev_ids)!=3 or len(test_ids)!=4 or dev_ids&test_ids or (dev_ids|test_ids)&set(manifest["excluded_prior_speaker_ids"]):
        raise ValueError("Non-independent test split")
    # Do not open test audio until choice and calibration are frozen.
    dev=synth_record(a.cache,manifest,"development_speakers");enc=Encoder(a.model)
    print("Encoder loaded",enc.parameter_metrics(),flush=True)
    enrolled_dev=enroll_group(dev,enc,"both",320032)
    print("Development enrollments",sum(e is not None for e in enrolled_dev.values()),"/3",flush=True)
    exemplar=next((segment(render(w,np.random.default_rng(1),"enroll")) for r,w in next(iter(dev.values())) if r["role"]=="enroll"),[])
    perf=benchmark(enc,exemplar[0][2]) if exemplar else enc.parameter_metrics()
    print("CPU benchmark",perf,flush=True)
    dev_rows=clip_group(dev,enc,enrolled_dev,"both",330033)
    print("Development clips",len(dev_rows),flush=True)
    dev_stream=stream_group(dev,enc,enrolled_dev,"both",340034,300)
    choice,alternatives=calibrate(dev_rows,dev_stream,enrolled_dev)
    freeze={"schema":"phonei-verifier-development-freeze-v1","chosen":choice,"development_choices":alternatives,
            "development_ids":sorted(dev_ids),"unopened_test_ids":sorted(test_ids),"encoder_sha256":WEIGHTS_SHA}
    (a.out/"development-freeze.json").write_text(json.dumps(freeze,indent=2)+"\n")
    print("Frozen dev-only choice",choice,flush=True)
    # Fresh test waveforms are first read here. No model/threshold adaptation.
    test=synth_record(a.cache,manifest,"fresh_test_speakers")
    enrolled_test=enroll_group(test,enc,choice["branch"],350035)
    rows=clip_group(test,enc,enrolled_test,choice["branch"],360036,True)
    print("Fresh test clips",len(rows),flush=True)
    stream=stream_group(test,enc,enrolled_test,choice["branch"],370037,600)
    positive=event_group(test,enc,enrolled_test,choice,380038)
    test_clip=clip_result(rows,enrolled_test,choice);baseline_clip=clip_result(rows,enrolled_test)
    test_stream=stream_result(stream,enrolled_test,choice);baseline_stream=stream_result(stream,enrolled_test)
    test_events=clip_result(positive,enrolled_test,choice);baseline_events=clip_result(positive,enrolled_test)
    diag=clip_result(rows,enrolled_test,choice,True);baseline_diag=clip_result(rows,enrolled_test,None,True)
    per={}
    for sid in test:
        r=[row for row in rows if row["sid"]==sid];ev=[row for row in positive if row["sid"]==sid]
        per[str(sid)]={"enrollment_valid":enroll_allowed(enrolled_test[sid],choice),
                       "legacy_enrollment_consistent":bool(enrolled_test[sid] and enrolled_test[sid]["legacy_valid"]),
                       "clips":clip_result(r,enrolled_test,choice),"events":clip_result(ev,enrolled_test,choice)}
    perf["process_peak_rss_kib_linux"]=resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    perf["actual_encoder_calls"]={k:len(v)for k,v in enc.latencies.items()}
    perf["per_candidate_median_seconds"]={k:float(np.median(v))for k,v in enc.latencies.items()if v}
    perf["template_fp32_bytes_per_person"]=3*(TIME_STEPS*(512 if choice["branch"]=="conv" else 768)+1024)*4
    gate=bool(test_clip["frr"]<=.10 and test_clip["far"]<=.001 and test_stream["raw_false_events"]==0 and test_events["frr"]<=.10 and all(enroll_allowed(e,choice)for e in enrolled_test.values()))
    report={"schema":"phonei-frozen-personal-verifier-research-v1","encoder_sha256":WEIGHTS_SHA,
            "voice_manifest_sha256":sha(a.cache/"manifest.json"),"development_freeze_sha256":sha(a.out/"development-freeze.json"),
            "distinct_synthetic_source_waves":len(manifest["records"]),"dev_ids":sorted(dev_ids),"fresh_test_ids":sorted(test_ids),
            "selected":choice,"fresh_test_clips":test_clip,"fresh_test_stream":test_stream,"fresh_positive_events":test_events,
            "fresh_per_synthetic_identity":per,"synthetic_ambiguity_and_replay_diagnostics":diag,
            "fixed_legacy_comparator":{"clips":baseline_clip,"stream":baseline_stream,"positive_events":baseline_events,"diagnostics":baseline_diag},
            "local_cpu_performance":perf,"synthetic_gate_passed":gate,"activation_authorized":False,
            "gate_criteria":"all 4 enrollment valid, independent fresh clip FRR<=10%, FAR<=0.1%, zero raw false events/600s, event recall>=90%; never automatic activation",
            "research_99_percent_target_met":bool(test_clip["frr"]<=.01 and test_clip["far"]<=.01 and test_stream["raw_false_events"]==0 and test_events["frr"]<=.01),
            "duration_seconds":round(time.time()-start,2),
            "limitations":["Synthetic preset identities and stochastic utterances, not consented natural user/device speech",
                "Personalization requires three separately authorized real enrollment recordings and representative negative tests before any use; no biometric/liveness or social intention claim",
                "Voice/speaker heuristic uses untrained global convolution statistics and is not a verified speaker authentication model; exact replay/homophones may pass",
                "300/600 seconds of synthetic audio cannot validate rare real-world false activation or battery",
                "Full DistilHuBERT checkpoint is large relative to mobile wake model; even convolution-only requires runtime/quantization/device parity and profiling, not bundled"]}
    (a.out/"evaluation.json").write_text(json.dumps(report,indent=2)+"\n")
    print(json.dumps({k:report[k]for k in ("selected","fresh_test_clips","fresh_test_stream","fresh_positive_events","fixed_legacy_comparator","local_cpu_performance","synthetic_gate_passed","duration_seconds")},indent=2),flush=True)


if __name__=="__main__":main()
