#!/usr/bin/env python3
"""Synthetic-only Hey Phonei portable KWS v1. No network, model APIs or real speech."""
import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
from fractions import Fraction
import hashlib
import json
import os
from pathlib import Path
import platform
import subprocess
import time
import numpy as np
from scipy import signal
import scipy
from sklearn.neural_network import MLPClassifier
import sklearn

RATE=16000
N=24000
FRAMES=148
BANDS=40
POOL=740
CLASSES=["wake","unknown","silence"]
TRAIN_VOICES=("kal16","rms","slt")
TEST_VOICES=("awb",)
# Text spellings and phonetic renderings; never turn an acoustic homophone into
# an contradictory negative. "Hey phony" is separately reported ambiguity.
POSITIVES=("Hey Phonei","Hey Phonai","Hey Phonau","Hey foe nee","Hey foe nigh",
           "Hey foe now","Hey phone ee","Hey phone eye","Hey phone ow",
           "Hey phonay","Hey foh knee","Hey foh nye")
NEGATIVES=("Phonei","Phonai","Phonau","foe nee","foe nigh","foe now",
           "Hey phone","Hey pony","Hey funny","Hey honey","Hey Tony","Hey Sony",
           "Hey Connie","Hey Ronnie","Hey Johnny","Hey bonnie","Hey sunny","Hey buddy",
           "Hey Phoebe","Hey Fiona","Hey Finley","Hey Annie","Hey money",
           "Hey there","Hi phone","Hi Phonei","Okay Phonei","Hello Phonei","Phone me",
           "Phone now","My phone","Find my phone","Call my phone","Hey full moon",
           "Hey come here","Hey take a photo","Hey show me","Open the camera",
           "Turn on the light","Read the message","Set the timer","What time is it",
           "Please open settings","Where is the train","A nice sunny day","I like my phone",
           "Can you hear me","Remember to call","Please send a message","Turn down volume",
           "The quick brown fox","What is next on the list","I will phone later",
           "Hey no","Hey come on","Hey fine","Hey Fonyo","Hey phon","Hey fan",
           "Please phone home","Hey phone a friend","Hey phone call")
NOVEL=("Hey snowy","Hey foodie","Hey Finny","Hey Fon","Hey phonics","Hey then",
       "Hey go now","Hey wake up","Hey fan me","Phone it now","She called the phone",
       "Get your mobile","The train is late","Open the weather forecast","We had lunch",
       "Please close the window","Move the file","A cup of coffee","Find the headphones")
AMBIG=("Hey phony","Hey phone knee","Hey foe knee")
HANN=(0.5-0.5*np.cos(2*np.pi*np.arange(400,dtype=np.float64)/399)).astype(np.float32)
FREQ=np.arange(257)*RATE/512
MEL=lambda f:2595*np.log10(1+f/700)
EDGES=700*(10**(np.linspace(MEL(125),MEL(7500),42)/2595)-1)
FILTER=np.maximum(0,np.minimum((FREQ[:,None]-EDGES[:-2])/(EDGES[1:-1]-EDGES[:-2]),
               (EDGES[2:]-FREQ[:,None])/(EDGES[2:]-EDGES[1:-1]))).astype(np.float32)


def features(pcm):
    if pcm.shape!=(N,) or pcm.dtype!=np.int16:raise ValueError("Expected 24000 PCM16 mono samples")
    x=pcm.astype(np.float32)/32768
    frames=np.lib.stride_tricks.sliding_window_view(x,400)[::160][:FRAMES]
    spec=np.fft.rfft(frames*HANN,512,axis=1)
    power=(spec.real**2+spec.imag**2).astype(np.float32)
    mel=np.log(np.maximum(power@FILTER,1e-10))
    return mel.reshape(37,4,20,2).mean(axis=(1,3)).reshape(POOL).astype(np.float32)


def synth(voice,phrase):
    # FFmpeg linked against the four reviewed CMU Flite model libraries.
    if voice not in TRAIN_VOICES+TEST_VOICES or not all(c.isascii() and (c.isalpha() or c==" ") for c in phrase):
        raise ValueError("Only reviewed voice and synthetic text")
    proc=subprocess.run(["ffmpeg","-nostdin","-hide_banner","-loglevel","error","-f","lavfi",
                         "-i",f"flite=text='{phrase}':voice={voice}","-ar","16000","-ac","1",
                         "-f","s16le","-"],check=True,stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=15)
    wave=np.frombuffer(proc.stdout,dtype="<i2").astype(np.float32)/32768
    if not len(wave) or np.max(np.abs(wave))<1e-4:raise RuntimeError("Empty synthetic speech")
    return trim(wave)


def trim(x):
    # Conservative energy-based endpoint detection preserving short onset/tail.
    peak=np.max(np.abs(x))
    envelope=signal.fftconvolve(x*x,np.ones(160,dtype=np.float32)/160,mode="same")
    active=np.flatnonzero(envelope>max((peak*.012)**2,1e-8))
    if not len(active):return x
    return x[max(0,active[0]-240):min(len(x),active[-1]+241)].copy()


def resample(x,factor):
    ratio=Fraction(float(factor)).limit_denominator(80)
    return signal.resample_poly(x,ratio.numerator,ratio.denominator).astype(np.float32)


def stretch_ola(x,factor):
    """Small independently sampled duration perturbation using overlap-add.
    This is synthetic DSP augmentation, not an accent or naturalness claim."""
    if abs(factor-1)<.035:return x
    grain=640;hop=320
    if len(x)<grain:return resample(x,factor)
    count=max(1,int(np.ceil((len(x)*factor-grain)/hop))+1)
    out=np.zeros(count*hop+grain,dtype=np.float32);weight=np.zeros_like(out)
    window=np.hanning(grain).astype(np.float32)
    for i in range(count):
        dest=i*hop
        target=min(max(0,int(dest/factor)),len(x)-grain)
        # Local correlation aligns overlapping speech grains (small bounded search).
        if i and np.any(weight[dest:dest+hop]>.01):
            prev=out[dest:dest+hop]/np.maximum(weight[dest:dest+hop],1e-5)
            choices=range(max(0,target-80),min(len(x)-grain,target+80)+1,20)
            target=max(choices,key=lambda j:float(np.dot(prev,x[j:j+hop])/(np.linalg.norm(x[j:j+hop])+1e-6)),default=target)
        out[dest:dest+grain]+=x[target:target+grain]*window
        weight[dest:dest+grain]+=window
    out/=np.maximum(weight,1e-5)
    return out[:max(1,round(len(x)*factor))]


def noise(rng,length):
    kind=int(rng.integers(0,5))
    w=rng.normal(0,1,length).astype(np.float32)
    if kind==1:w=signal.lfilter([.2],[1,-.80],w).astype(np.float32)
    elif kind==2:w=signal.lfilter([.05],[1,-.95],w).astype(np.float32)
    elif kind==3:
        t=np.arange(length)/RATE
        f=float(rng.choice([50,60]))
        w=(.23*w+np.sin(2*np.pi*f*t+rng.uniform(0,2*np.pi))+
           .35*np.sin(2*np.pi*2*f*t+rng.uniform(0,2*np.pi))).astype(np.float32)
    elif kind==4:
        w*=.15
        for _ in range(int(rng.integers(1,8))):
            start=int(rng.integers(0,max(1,length-150)));size=min(length-start,int(rng.integers(30,150)))
            w[start:start+size]+=rng.normal(0,1,size)*np.hanning(size)
    return w/(np.sqrt(np.mean(w*w))+1e-7)


def pcm16(x):
    return np.clip(np.rint(x*32768),-32768,32767).astype(np.int16)


def augment(wave,rng,label):
    if label==2:
        if rng.random()<.18:return np.zeros(N,dtype=np.int16)
        return pcm16(noise(rng,N)*10**(rng.uniform(-55,-15)/20))
    x=wave.copy()
    # Independent duration and pitch factors, bounded; perturbation does not
    # substitute for held-out human accent/speaker validation.
    pitch=float(rng.uniform(.87,1.14));speed=float(rng.uniform(.82,1.24))
    x=resample(x,1/pitch)
    x=stretch_ola(x,pitch/speed)
    if label==0 and len(x)>N-1500:x=resample(x,(N-1500)/len(x))
    if len(x)>N:
        start=int(rng.integers(0,len(x)-N+1));x=x[start:start+N]
    # Sparse synthetic room impulse, original speech remains dominant.
    if rng.random()<.65 and len(x)<N:
        out=np.pad(x,(0,1200))
        for _ in range(int(rng.integers(1,4))):
            delay=int(rng.integers(50,1200));out[delay:delay+len(x)]+=x*rng.uniform(.04,.24)
        x=out[:N]
    # Relative intensity, random placement across rolling inference window.
    x=x/(max(np.max(np.abs(x)),.001))*10**(rng.uniform(-26,-3)/20)
    buf=np.zeros(N,dtype=np.float32)
    offset=int(rng.integers(0,N-len(x)+1));buf[offset:offset+len(x)]=x
    if rng.random()<.85:
        snr=float(rng.uniform(5,38))
        rms=float(np.sqrt(np.mean(x*x)))
        buf+=noise(rng,N)*rms*10**(-snr/20)
    return pcm16(buf)


def build_cache(cache_dir):
    cache_dir.mkdir(parents=True,exist_ok=True)
    work=[(v,p) for v in TRAIN_VOICES+TEST_VOICES for p in POSITIVES+NEGATIVES+NOVEL+AMBIG]
    def one(key):
        voice,phrase=key
        key_id=hashlib.sha256((voice+"\0"+phrase).encode()).hexdigest()
        file=cache_dir/(key_id+".npy")
        if file.is_file():return key,np.load(file,allow_pickle=False)
        wave=synth(voice,phrase);np.save(file,wave,allow_pickle=False);return key,wave
    with ThreadPoolExecutor(max_workers=4) as pool:
        result=dict(pool.map(one,work))
    print("Synthesized distinct voice/text pairs:",len(result),flush=True)
    return result


def generate(cache,voices,negative_prompts,counts,seed):
    rng=np.random.default_rng(seed)
    x=np.empty((sum(counts),POOL),np.float32);y=np.empty(sum(counts),np.int64)
    metadata=[];golden=None;idx=0
    for label,n in enumerate(counts):
        phrases=POSITIVES if label==0 else negative_prompts
        for j in range(n):
            if label==2:voice="noise";phrase="procedural";wave=None
            else:
                # cycle every voice and phrase, shuffle offsets with an independent seed
                voice=voices[j%len(voices)]
                phrase=phrases[(j//len(voices)+int(rng.integers(0,len(phrases))))%len(phrases)]
                wave=cache[voice,phrase]
            pcm=augment(wave,rng,label)
            x[idx]=features(pcm);y[idx]=label
            metadata.append((voice,phrase))
            if golden is None and label==0:golden=pcm.copy()
            idx+=1
    order=rng.permutation(len(y))
    return x[order],y[order],[metadata[i] for i in order],golden


def normalize(x,mean,std):
    return np.clip((x-mean)/std,-8,8).astype(np.float32)


def export_weights(clf):
    layers=[]
    for weights,bias in zip(clf.coefs_,clf.intercepts_):
        scale=max(float(np.max(np.abs(weights)))/127,1e-9)
        q=np.clip(np.rint(weights/scale),-127,127).astype(np.int8)
        layers.append({"input":int(q.shape[0]),"output":int(q.shape[1]),
                       "weights_int8_base64":base64.b64encode(q.tobytes(order="C")).decode(),
                       "scale":scale,"bias":[float(v) for v in bias]})
    return layers


def infer(x,layers):
    for i,layer in enumerate(layers):
        w=np.frombuffer(base64.b64decode(layer["weights_int8_base64"]),np.int8).reshape(layer["input"],layer["output"])
        x=x@(w.astype(np.float32)*layer["scale"])+np.asarray(layer["bias"],dtype=np.float32)
        if i+1<len(layers):x=np.maximum(x,0)
    logits=x
    ex=np.exp(logits-logits.max(axis=1,keepdims=True));return logits,ex/ex.sum(axis=1,keepdims=True)


def choose_threshold(prob,y,target=.01):
    """Calibrate only on validation: among <= target false-accept windows, maximize recall."""
    neg=prob[y!=0,0]
    candidates=np.unique(np.r_[.50,.65,.75,.85,.90,.95,.97,.99,.995,.999,neg,np.nextafter(neg,1.0)])
    options=[]
    for threshold in candidates:
        if not .5<=threshold<=1:continue
        detected=prob[:,0]>=threshold
        far=float(np.mean(detected[y!=0]));frr=float(np.mean(~detected[y==0]))
        if far<=target:options.append((frr,far,float(threshold)))
    return min(options,default=(1.0,0.0,1.0))


def evaluate(prob,y,threshold,meta):
    pred=np.argmax(prob,axis=1);det=prob[:,0]>=threshold
    confusion=[[int(np.sum((y==a)&(pred==b))) for b in range(3)] for a in range(3)]
    misses=int(np.sum((y==0)&~det));false=int(np.sum((y!=0)&det))
    row={"counts":{c:int(np.sum(y==i)) for i,c in enumerate(CLASSES)},
         "accuracy_argmax":float(np.mean(pred==y)),"confusion_actual_rows_pred_cols":confusion,
         "threshold":threshold,"false_reject_count":misses,"false_accept_count":false,
         "false_reject_rate_per_positive_clip":misses/max(1,int(np.sum(y==0))),
         "false_accept_rate_per_negative_clip":false/max(1,int(np.sum(y!=0))),
         "false_accept_unknown_count":int(np.sum((y==1)&det)),"false_accept_silence_count":int(np.sum((y==2)&det)),
         "voice_counts":{v:sum(1 for a,_ in meta if a==v) for v in sorted({a for a,_ in meta})}}
    errors={}
    for i,(_,phrase) in enumerate(meta):
        if y[i]==1 and det[i]:errors[phrase]=errors.get(phrase,0)+1
    row["false_accept_phrases"]=dict(sorted(errors.items(),key=lambda x:-x[1])[:20])
    return row


def json_write(path,value):
    path.write_text(json.dumps(value,ensure_ascii=True,allow_nan=False,separators=(",",":"))+"\n")


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--out",type=Path,required=True);parser.add_argument("--epochs",type=int,default=25)
    parser.add_argument("--train-per-class",type=int,default=2000)
    parser.add_argument("--val-per-class",type=int,default=300)
    parser.add_argument("--test-per-class",type=int,default=500)
    args=parser.parse_args()
    if not 1<=args.epochs<=100:parser.error("bounded epochs")
    if not all(10<=n<=20000 for n in (args.train_per_class,args.val_per_class,args.test_per_class)):parser.error("bounded synthetic counts")
    start=time.time();args.out.mkdir(parents=True,exist_ok=True)
    cache=build_cache(args.out/"tts_cache")
    datasets=[]
    for split,voices,prompts,counts,seed in (
        ("train",TRAIN_VOICES,NEGATIVES,(args.train_per_class,args.train_per_class*2,args.train_per_class),11001),
        ("validation",TRAIN_VOICES,NEGATIVES+NOVEL,(args.val_per_class,args.val_per_class*2,args.val_per_class),22002),
        ("test",TEST_VOICES,NEGATIVES+NOVEL,(args.test_per_class,args.test_per_class*2,args.test_per_class),33003)):
        print("Building",split,counts,flush=True)
        values=generate(cache,voices,prompts,counts,seed);datasets.append(values)
    (x,y,tm,_),(v,vy,vm,_),(te,ty,tem,golden)=datasets
    mean=x.mean(axis=0,dtype=np.float64).astype(np.float32)
    std=np.maximum(x.std(axis=0,dtype=np.float64),.1).astype(np.float32)
    x=normalize(x,mean,std);v=normalize(v,mean,std);te=normalize(te,mean,std)
    clf=MLPClassifier(hidden_layer_sizes=(64,32),activation="relu",solver="adam",alpha=.001,
                      batch_size=128,learning_rate_init=.002,max_iter=1,random_state=44004)
    best=None;history=[]
    for epoch in range(1,args.epochs+1):
        clf.partial_fit(x,y,classes=np.arange(3))
        layers=export_weights(clf)
        _,vp=infer(v,layers)
        frr,far,threshold=choose_threshold(vp,vy)
        history.append({"epoch":epoch,"training_loss":float(clf.loss_),"val_frr":frr,"val_far":far,"threshold":threshold})
        score=(frr,far,-float(np.mean(np.argmax(vp,axis=1)==vy)))
        if best is None or score<best[0]:best=(score,layers,threshold,epoch)
        print(f"epoch={epoch} loss={clf.loss_:.4f} validation_frr={frr:.4f} validation_far={far:.4f} threshold={threshold:.6f}",flush=True)
    _,layers,threshold,epoch=best
    _,tp=infer(te,layers);_,vp=infer(v,layers);_,trp=infer(x,layers)
    test=evaluate(tp,ty,threshold,tem)
    validation=evaluate(vp,vy,threshold,vm);train=evaluate(trp,y,threshold,tm)
    # Acoustic homophones are not negative labels. Report activation honestly.
    arng=np.random.default_rng(55005);ambiguity=[]
    for p in AMBIG:
        aa=np.stack([features(augment(cache[(TEST_VOICES[0],p)],arng,0)) for _ in range(40)])
        _,pp=infer(normalize(aa,mean,std),layers)
        ambiguity.append({"phrase":p,"count":len(pp),"triggered":int(np.sum(pp[:,0]>=threshold))})
    # Synthetic-only provisional gate; even pass does not authorize default-on.
    gate=test["false_reject_rate_per_positive_clip"]<=.10 and test["false_accept_rate_per_negative_clip"]<=.01
    model={"schema":"phonei-kws-mlp-v1","sample_rate":RATE,"window_samples":N,
        "frame_samples":400,"hop_samples":160,"fft":512,"frames":148,"mel_bands":40,
        "mel_low_hz":125,"mel_high_hz":7500,"log_epsilon":1e-10,
        "pool_time":4,"pool_frequency":2,"input_features":740,"classes":CLASSES,
        "mean":[float(i) for i in mean],"std":[float(i) for i in std],"normalize_clip":8,
        "layers":layers,"wake_threshold":threshold,"consecutive_windows":2,
        "synthetic_gate_passed":bool(gate),"default_enabled":False}
    model_file=args.out/"hey-phonei-v1.json";json_write(model_file,model)
    f=features(golden);norm=normalize(f[None,:],mean,std);gl,gp=infer(norm,layers)
    fixture={"schema":"phonei-kws-golden-v1","source":"held-out synthetic test wake example",
             "pcm16le_base64":base64.b64encode(golden.astype("<i2").tobytes()).decode(),
             "pooled_f32le_base64":base64.b64encode(f.astype("<f4").tobytes()).decode(),
             "logits":[float(i) for i in gl[0]],"probabilities":[float(i) for i in gp[0]]}
    json_write(args.out/"golden.json",fixture)
    fw=subprocess.run(["ffmpeg","-version"],stdout=subprocess.PIPE,check=True,text=True).stdout.splitlines()[0]
    report={"schema":"phonei-kws-synthetic-evaluation-v1","model_sha256":hashlib.sha256(model_file.read_bytes()).hexdigest(),
            "model_bytes":model_file.stat().st_size,"train":train,"validation":validation,"held_out_test":test,
            "ambiguity_probe":ambiguity,"training_voices":list(TRAIN_VOICES),"held_out_voices":list(TEST_VOICES),
            "distinct_voice_text_pairs":len(cache),"selected_epoch":epoch,"epochs":args.epochs,
            "threshold_selection":"validation-only <=1% false accept per negative clip; minimize false reject",
            "synthetic_gate_passed":bool(gate),"gate_criteria":"held-out synthetic clip FRR<=10%, FAR<=1%; never production enablement",
            "history":history,"seed":{"train":11001,"validation":22002,"test":33003,"mlp":44004,"ambiguity":55005},
            "duration_seconds":round(time.time()-start,2),"versions":{"python":platform.python_version(),"numpy":np.__version__,
                "scipy":scipy.__version__,"sklearn":sklearn.__version__,"ffmpeg":fw},
            "limitations":["synthetic clips from Flite voices only","validation shares training voice families with independent seeds",
                "one wholly held-out synthetic voice, no real users/acoustic environment or continuous-hours FAR",
                "window FAR is not false accepts per hour; no human voice or production accuracy estimate",
                "no GPU/Colab run was verified; CPU portable MLP baseline, not microWakeWord/TFLite"]}
    json_write(args.out/"evaluation.json",report)
    print(json.dumps({"model_sha256":report["model_sha256"],"model_bytes":report["model_bytes"],"test":test,
                     "synthetic_gate_passed":gate,"duration_seconds":report["duration_seconds"]},indent=2),flush=True)


if __name__=="__main__":main()
