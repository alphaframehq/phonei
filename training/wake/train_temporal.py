#!/usr/bin/env python3
"""Train a compact temporal CNN on local synthetic Flite + licensed Kokoro voices."""
import argparse
import base64
import copy
import hashlib
import json
import time
from pathlib import Path
import numpy as np
import torch
from torch import nn
from torch.nn import functional as F
from train import (RATE,N,POOL,CLASSES,TRAIN_VOICES,TEST_VOICES,POSITIVES,NEGATIVES,NOVEL,
    AMBIG,features,build_cache,trim,resample,stretch_ola,noise,pcm16,normalize,json_write,evaluate)
from synthesize_neural import MODEL_SHA, VOICES_SHA, POSITIVES as NEURAL_POS, NEGATIVES as NEURAL_NEG
from synthesize_neural import sha

NEURAL_TRAIN=("af_heart","am_michael","hm_omega")
NEURAL_VAL=("bf_emma",)
NEURAL_TEST=("af_sarah","hm_psi")
HARD=set(("Phonei","Phonai","Phonau","foe nee","foe nigh","foe now","Hey phone","Hey pony",
          "Hey funny","Hey honey","Hey Tony","Hey Sony","Hey money","Hey phone call","Hi Phonei",
          "Hello Phonei","Okay Phonei","Phone me","Phone now","My phone","Hey phon","Hey fan"))


def load_neural(path):
    path=Path(path);manifest=json.loads((path/"manifest.json").read_text())
    if manifest["model_sha256"]!=MODEL_SHA or manifest["voices_sha256"]!=VOICES_SHA:
        raise ValueError("Neural synthesis model provenance mismatch")
    result={}
    for r in manifest["records"]:
        file=path/r["file"]
        if file.parent!=path or sha(file)!=r["sha256"] or r["sample_rate"]!=24000:
            raise ValueError("Neural waveform hash or format mismatch")
        a=np.load(file,allow_pickle=False)
        if a.ndim!=1 or len(a)!=r["samples"] or not np.isfinite(a).all():raise ValueError("Bad neural waveform")
        result[(r["voice"],r["phrase"])]=trim(resample(a.astype(np.float32),2/3))
    return result,manifest


def voice_prompts(cache,voice,label,include_novel):
    if voice in TRAIN_VOICES+TEST_VOICES:
        return POSITIVES if label==0 else NEGATIVES+(NOVEL if include_novel else ())
    return tuple(NEURAL_POS if label==0 else NEURAL_NEG)


def augment_fast(wave,rng,label):
    if label==2:
        if rng.random()<.18:return np.zeros(N,dtype=np.int16)
        return pcm16(noise(rng,N)*10**(rng.uniform(-60,-13)/20))
    # Moderate combined rate/pitch jitter; independent OLA duration perturbation
    # on a subset. Stronger realistic variability comes from heterogeneous TTS.
    pitch=float(rng.uniform(.86,1.15));speed=float(rng.uniform(.83,1.22))
    x=resample(wave,1/pitch)
    if rng.random()<.35:x=stretch_ola(x,pitch/speed)
    if label==0 and len(x)>N-1600:x=resample(x,(N-1600)/len(x))
    if len(x)>N:
        j=int(rng.integers(0,len(x)-N+1));x=x[j:j+N]
    if rng.random()<.5 and len(x)<N:
        out=np.pad(x,(0,1000))
        for _ in range(int(rng.integers(1,3))):
            d=int(rng.integers(70,1000));out[d:d+len(x)]+=x*rng.uniform(.04,.19)
        x=out[:N]
    x=x/max(np.max(np.abs(x)),.001)*10**(rng.uniform(-23,-3)/20)
    buf=np.zeros(N,np.float32)
    offset=int(rng.integers(0,N-len(x)+1));buf[offset:offset+len(x)]=x
    if rng.random()<.8:
        rms=float(np.sqrt(np.mean(x*x)));buf+=noise(rng,N)*rms*10**(-rng.uniform(7,38)/20)
    return pcm16(buf)


def generate(cache,voices,counts,seed,include_novel=False):
    rng=np.random.default_rng(seed)
    x=np.empty((sum(counts),POOL),np.float32);y=np.empty(len(x),np.int64);meta=[];golden=None;i=0
    for label,count in enumerate(counts):
        for j in range(count):
            if label==2:voice="noise";phrase="procedural";wave=None
            else:
                voice=voices[j%len(voices)]
                options=voice_prompts(cache,voice,label,include_novel)
                if label==1 and rng.random()<.65:
                    nearby=[p for p in options if p in HARD]
                    if nearby:options=nearby
                phrase=str(rng.choice(options));wave=cache[(voice,phrase)]
            pcm=augment_fast(wave,rng,label)
            # TV-like competing *synthetic* speech. Negatives never contain full
            # wake phrase; positives mix unrelated speech more quietly.
            if label!=2 and rng.random()<(.25 if label==0 else .37):
                other=str(rng.choice(voices));p=str(rng.choice(voice_prompts(cache,other,1,include_novel)))
                bg=augment_fast(cache[(other,p)],rng,1).astype(np.float32)/32768
                fg=pcm.astype(np.float32)/32768
                ratio=(np.sqrt(np.mean(fg*fg))+1e-6)/(np.sqrt(np.mean(bg*bg))+1e-6)
                pcm=pcm16(fg+bg*ratio*10**(-rng.uniform(12,27 if label==0 else 15)/20))
            x[i]=features(pcm);y[i]=label;meta.append((voice,phrase))
            if golden is None and label==0:golden=pcm.copy()
            i+=1
            if i%1000==0:print("Generated",i,"/",len(x),flush=True)
    order=rng.permutation(len(y));return x[order],y[order],[meta[j] for j in order],golden


class TemporalNet(nn.Module):
    def __init__(self):
        super().__init__()
        self.convs=nn.ModuleList([nn.Conv1d(20,24,5,padding=2),
            nn.Conv1d(24,32,5,padding=4,dilation=2),nn.Conv1d(32,48,5,padding=8,dilation=4)])
        self.dense=nn.Linear(96,3)
        self.dropout=nn.Dropout(.12)
    def forward(self,x):
        x=x.reshape(-1,37,20).transpose(1,2)
        for conv in self.convs:x=F.relu(conv(x))
        x=torch.cat((x.mean(dim=2),x.amax(dim=2)),dim=1)
        return self.dense(self.dropout(x))


def quantize(model):
    result=copy.deepcopy(model).eval();layers=[]
    for conv,quant in zip(model.convs,result.convs):
        w=conv.weight.detach().cpu().numpy()
        scale=max(float(np.max(np.abs(w)))/127,1e-9);q=np.clip(np.rint(w/scale),-127,127).astype(np.int8)
        quant.weight.data.copy_(torch.from_numpy(q.astype(np.float32)*scale))
        q=q.transpose(2,1,0).copy() # kernel,input,output
        layers.append({"type":"conv1d","kernel":5,"stride":1,"dilation":conv.dilation[0],
            "padding":conv.padding[0],"input":conv.in_channels,"output":conv.out_channels,
            "weights_int8_base64":base64.b64encode(q.tobytes()).decode(),"scale":scale,
            "bias":[float(x) for x in conv.bias.detach().cpu().numpy()]})
    w=model.dense.weight.detach().cpu().numpy();scale=max(float(np.max(np.abs(w)))/127,1e-9)
    q=np.clip(np.rint(w/scale),-127,127).astype(np.int8)
    result.dense.weight.data.copy_(torch.from_numpy(q.astype(np.float32)*scale))
    layers.append({"type":"dense","input":96,"output":3,"weights_int8_base64":base64.b64encode(q.T.copy().tobytes()).decode(),
                   "scale":scale,"bias":[float(x) for x in model.dense.bias.detach().cpu().numpy()]})
    return result,layers


def from_layers(layers):
    net=TemporalNet().eval()
    for i,conv in enumerate(net.convs):
        layer=layers[i];q=np.frombuffer(base64.b64decode(layer["weights_int8_base64"]),np.int8)
        w=q.reshape(5,conv.in_channels,conv.out_channels).transpose(2,1,0).copy()
        conv.weight.data.copy_(torch.from_numpy(w.astype(np.float32)*layer["scale"]))
        conv.bias.data.copy_(torch.tensor(layer["bias"],dtype=torch.float32))
    l=layers[-1];w=np.frombuffer(base64.b64decode(l["weights_int8_base64"]),np.int8).reshape(96,3).T.copy()
    net.dense.weight.data.copy_(torch.from_numpy(w.astype(np.float32)*l["scale"]))
    net.dense.bias.data.copy_(torch.tensor(l["bias"],dtype=torch.float32))
    return net


@torch.inference_mode()
def predict(model,x):
    model.eval();logits=[]
    for i in range(0,len(x),256):logits.append(model(torch.from_numpy(x[i:i+256])).numpy())
    z=np.concatenate(logits);ex=np.exp(z-z.max(axis=1,keepdims=True));return z,ex/ex.sum(axis=1,keepdims=True)


def calibrate(prob,y):
    # Never use held-out samples for threshold selection. Threshold must remain
    # in the runtime's supported [0.5,1) range, even if no feasible operating point.
    neg=prob[y!=0,0]
    candidates=np.unique(np.r_[.5,.6,.7,.8,.9,.95,.98,.99,.995,.999,.999999,neg,np.nextafter(neg,np.float32(1))])
    options=[]
    for th in candidates:
        if not .5<=th<1:continue
        d=(prob[:,0]>=th)&(prob[:,0]>prob[:,1])&(prob[:,0]>prob[:,2])
        fa=float(np.mean(d[y!=0]));fr=float(np.mean(~d[y==0]))
        if fa<=.01:options.append((fr,fa,float(th)))
    return min(options,default=(1.0,1.0,.999999))


def per_voice(prob,y,threshold,meta):
    out={}
    for voice in sorted({v for v,_ in meta}):
        idx=np.asarray([v==voice for v,_ in meta])
        out[voice]=evaluate(prob[idx],y[idx],threshold,[m for m,k in zip(meta,idx) if k])
    engine={}
    for label in ("flite","kokoro","noise"):
        idx=np.asarray([("noise" if v=="noise" else "flite" if v in TRAIN_VOICES+TEST_VOICES else "kokoro")==label for v,_ in meta])
        if np.any(idx):engine[label]=evaluate(prob[idx],y[idx],threshold,[m for m,k in zip(meta,idx) if k])
    return out,engine


def main():
    p=argparse.ArgumentParser();p.add_argument("--flite-cache",type=Path,required=True)
    p.add_argument("--neural-cache",type=Path,required=True);p.add_argument("--out",type=Path,required=True)
    p.add_argument("--epochs",type=int,default=30);p.add_argument("--train-per-class",type=int,default=1800)
    p.add_argument("--val-per-class",type=int,default=300);p.add_argument("--test-per-class",type=int,default=450)
    p.add_argument("--threads",type=int,default=4);a=p.parse_args()
    if not 1<=a.threads<=4 or not 1<=a.epochs<=100:raise ValueError("Bounded CPU training")
    if not all(10<=n<=20000 for n in (a.train_per_class,a.val_per_class,a.test_per_class)):raise ValueError("Bounded samples")
    torch.set_num_threads(a.threads);torch.set_num_interop_threads(1);torch.manual_seed(77007)
    start=time.time();a.out.mkdir(parents=True,exist_ok=True)
    neural,manifest=load_neural(a.neural_cache);cache={**build_cache(a.flite_cache),**neural}
    train_voices=TRAIN_VOICES+NEURAL_TRAIN;val_voices=NEURAL_VAL;test_voices=TEST_VOICES+NEURAL_TEST
    nt,nv,ne=a.train_per_class,a.val_per_class,a.test_per_class
    print("TRAIN voices",train_voices,flush=True)
    x,y,tm,_=generate(cache,train_voices,(nt,nt*2,nt),88008)
    print("VAL distinct voice",val_voices,flush=True)
    v,vy,vm,_=generate(cache,val_voices,(nv,nv*2,nv),99009)
    print("TEST distinct voices",test_voices,flush=True)
    te,ty,tem,golden=generate(cache,test_voices,(ne,ne*2,ne),111011,True)
    # Per-band broadcast normalization preserves temporal translation equivariance.
    frames=x.reshape(-1,20);mu=frames.mean(axis=0,dtype=np.float64).astype(np.float32)
    sig=np.maximum(frames.std(axis=0,dtype=np.float64),.1).astype(np.float32)
    mean=np.tile(mu,37);std=np.tile(sig,37)
    x=normalize(x,mean,std);v=normalize(v,mean,std);te=normalize(te,mean,std)
    train_net=TemporalNet()
    optimizer=torch.optim.AdamW(train_net.parameters(),lr=.002,weight_decay=.0003)
    scheduler=torch.optim.lr_scheduler.CosineAnnealingLR(optimizer,T_max=a.epochs,eta_min=.0004)
    rng=np.random.default_rng(121012);history=[];best=None
    for epoch in range(1,a.epochs+1):
        train_net.train();order=rng.permutation(len(y));losses=[]
        for i in range(0,len(order),128):
            idx=order[i:i+128];xb=torch.from_numpy(x[idx].copy());yb=torch.from_numpy(y[idx])
            # Small band/time masks using train mean, never touching held-out data.
            b=xb.reshape(-1,37,20)
            if rng.random()<.5:
                at=int(rng.integers(0,19));b[:,:,at:at+1]=0
            if rng.random()<.5:
                at=int(rng.integers(0,35));b[:,at:at+2,:]=0
            optimizer.zero_grad();loss=F.cross_entropy(train_net(xb),yb);loss.backward()
            torch.nn.utils.clip_grad_norm_(train_net.parameters(),5);optimizer.step();losses.append(float(loss.detach()))
        scheduler.step()
        quant,layers=quantize(train_net);_,vp=predict(quant,v)
        fr,fa,threshold=calibrate(vp,vy)
        step={"epoch":epoch,"loss":float(np.mean(losses)),"val_frr":fr,"val_far":fa,"threshold":threshold,
              "val_accuracy_argmax":float(np.mean(np.argmax(vp,axis=1)==vy))}
        score=(fr,fa,-step["val_accuracy_argmax"])
        if best is None or score<best[0]:best=(score,layers,threshold,epoch)
        history.append(step);print(json.dumps(step),flush=True)
    _,layers,threshold,epoch=best;quant=from_layers(layers)
    _,tp=predict(quant,te);_,vp=predict(quant,v);_,trp=predict(quant,x)
    tr=evaluate(trp,y,threshold,tm);val=evaluate(vp,vy,threshold,vm);test=evaluate(tp,ty,threshold,tem)
    byvoice,byengine=per_voice(tp,ty,threshold,tem)
    # The initial Flite-only benchmark already informed architecture choice;
    # therefore independent neural held-outs are the primary not-seen voice gate.
    neural_test=byengine.get("kokoro",{})
    gate=(test["false_reject_rate_per_positive_clip"]<=.10 and test["false_accept_rate_per_negative_clip"]<=.01
          and neural_test.get("false_reject_rate_per_positive_clip",1)<=.10
          and neural_test.get("false_accept_rate_per_negative_clip",1)<=.01)
    ambiguity=[];arng=np.random.default_rng(131013)
    for voice in test_voices:
        p="Hey phony"
        aa=np.stack([features(augment_fast(cache[voice,p],arng,0)) for _ in range(40)])
        _,pp=predict(quant,normalize(aa,mean,std))
        ambiguity.append({"voice":voice,"phrase":p,"count":len(pp),"triggered":int(np.sum(pp[:,0]>=threshold))})
    model={"schema":"phonei-kws-temporal-v2","sample_rate":RATE,"window_samples":N,
      "frame_samples":400,"hop_samples":160,"fft":512,"frames":148,"mel_bands":40,
      "mel_low_hz":125,"mel_high_hz":7500,"log_epsilon":1e-10,"pool_time":4,"pool_frequency":2,
      "input_features":740,"classes":CLASSES,"mean":[float(i) for i in mean],"std":[float(i) for i in std],
      "normalize_clip":8,"pooling":"global_mean_max","layers":layers,"wake_threshold":threshold,
      "consecutive_windows":2,"synthetic_gate_passed":bool(gate),"default_enabled":False}
    model_file=a.out/"hey-phonei-v2.json";json_write(model_file,model)
    f=features(golden);gl,gp=predict(quant,normalize(f[None,:],mean,std))
    fixture={"schema":"phonei-kws-golden-v1","source":"held-out synthetic wake example, temporal v2",
      "pcm16le_base64":base64.b64encode(golden.astype("<i2").tobytes()).decode(),
      "pooled_f32le_base64":base64.b64encode(f.astype("<f4").tobytes()).decode(),
      "logits":[float(i) for i in gl[0]],"probabilities":[float(i) for i in gp[0]]}
    json_write(a.out/"golden.json",fixture)
    report={"schema":"phonei-kws-temporal-evaluation-v2","model_sha256":sha(model_file),
      "model_bytes":model_file.stat().st_size,"training_voices":list(train_voices),"validation_voices":list(val_voices),
      "heldout_test_voices":list(test_voices),"distinct_flite_pairs":len(cache)-len(neural),
      "distinct_kokoro_pairs":len(neural),"training":tr,"validation":val,"held_out_test":test,
      "heldout_by_voice":byvoice,"heldout_by_engine":byengine,"ambiguity_probe":ambiguity,
      "threshold_selection":"validation BF Emma only, <=1% false positive clip rate; no heldout threshold tuning",
      "selected_epoch":epoch,"epochs":a.epochs,"history":history,
      "synthetic_gate_passed":bool(gate),"gate_criteria":"overall AND independent neural synthetic clip FRR<=10%, FAR<=1%; never production enable",
      "seed":{"torch":77007,"train":88008,"validation":99009,"test":111011,"optimizer":121012,"ambiguity":131013},
      "neural_model_sha256":manifest["model_sha256"],"neural_voice_pack_sha256":manifest["voices_sha256"],
      "duration_seconds":round(time.time()-start,2),"torch_version":torch.__version__,
      "limitations":["No human/device/TV recordings, local synthetic voices only; never claim production 99% accuracy",
      "Flite awb informed earlier baseline architecture diagnosis; independent neural voices af_sarah and hm_psi were held entirely out from v2 fit/validation",
      "BF Emma validation voice not used in training; negative neural test has independent voices and random seeds; novel hard phrases on awb only",
      "Intention is not observable from an identical acoustic wake phrase; ambiguity explicitly probed"]}
    json_write(a.out/"evaluation.json",report)
    print(json.dumps({"model_sha256":report["model_sha256"],"bytes":report["model_bytes"],"test":test,
                      "heldout_by_engine":byengine,"gate":bool(gate),"seconds":report["duration_seconds"]},indent=2),flush=True)


if __name__=="__main__":main()
