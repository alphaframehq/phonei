#!/usr/bin/env python3
"""Convert trusted synthetic model/golden JSON to bounded data-only Java fixture and verify parity.
No network, training, app package, or activation. Usage: python3 tests/wake/verify_trained_parity.py MODEL GOLDEN
"""
import base64
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import sys
import tempfile

def main():
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    data=Path(sys.argv[1]).read_bytes()
    golden_data=Path(sys.argv[2]).read_bytes()
    if len(data)>250_000 or len(golden_data)>150_000:
        raise ValueError("Oversized model or fixture")
    model=json.loads(data)
    golden=json.loads(golden_data)
    version={"phonei-kws-mlp-v1":1,"phonei-kws-temporal-v2":2}[model["schema"]]
    if model["default_enabled"] is not False or type(model["synthetic_gate_passed"]) is not bool:
        raise ValueError("Invalid enable/gate metadata")
    exact={"sample_rate":16000,"window_samples":24000,"frame_samples":400,"hop_samples":160,"fft":512,
           "frames":148,"mel_bands":40,"mel_low_hz":125,"mel_high_hz":7500,"log_epsilon":1e-10,
           "pool_time":4,"pool_frequency":2,"input_features":740,"normalize_clip":8,
           "classes":["wake","unknown","silence"]}
    if any(model.get(k)!=v for k,v in exact.items()):
        raise ValueError("Frontend contract mismatch")
    if golden.get("schema")!="phonei-kws-golden-v1":
        raise ValueError("Unknown golden fixture")
    print("Model SHA256",hashlib.sha256(data).hexdigest(),"bytes",len(data),"gate",model["synthetic_gate_passed"],flush=True)
    here=Path(__file__).resolve().parents[2]
    with tempfile.TemporaryDirectory(prefix="phonei-parity-") as tmp:
        tmp=Path(tmp)
        with (tmp/"fixture.bin").open("wb") as out:
            def floats(xs,n):
                if len(xs)!=n:raise ValueError("Fixture shape")
                out.write(struct.pack(">"+str(n)+"f",*xs))
            def layer(l,inp,outp,multiplier=1):
                if l["input"]!=inp or l["output"]!=outp:raise ValueError("Layer dimension")
                w=base64.b64decode(l["weights_int8_base64"],validate=True)
                if len(w)!=multiplier*inp*outp:raise ValueError("Weight length")
                out.write(struct.pack(">f",l["scale"]));out.write(w);floats(l["bias"],outp)
            out.write(struct.pack(">i?",version,model["synthetic_gate_passed"]))
            floats(model["mean"],740);floats(model["std"],740)
            if version==1:
                if len(model["layers"])!=3:raise ValueError("Layer count")
                for l,inp,outp in zip(model["layers"],[740,64,32],[64,32,3]):layer(l,inp,outp)
            else:
                if len(model["layers"])!=4 or model["pooling"]!="global_mean_max":raise ValueError("Temporal contract")
                for i,(l,inp,outp) in enumerate(zip(model["layers"],[20,24,32],[24,32,48])):
                    if (l["type"],l["kernel"],l["dilation"],l["stride"],l["padding"])!=("conv1d",5,1<<i,1,2<<i):
                        raise ValueError("Temporal convolution contract")
                    layer(l,inp,outp,5)
                if model["layers"][3]["type"]!="dense":raise ValueError("Dense output")
                layer(model["layers"][3],96,3)
            out.write(struct.pack(">fi",model["wake_threshold"],model["consecutive_windows"]))
            out.write(struct.pack(">24000h",*struct.unpack("<24000h",base64.b64decode(golden["pcm16le_base64"],validate=True))))
            floats(struct.unpack("<740f",base64.b64decode(golden["pooled_f32le_base64"],validate=True)),740)
            floats(golden["logits"],3);floats(golden["probabilities"],3)
        files=[here/"src/com/phonei/app"/x for x in ["KeywordFrontend.java","KeywordModel.java","TemporalKeywordModel.java"]]
        files.append(here/"tests/wake/TrainedKeywordParity.java")
        subprocess.run(["javac","-source","8","-target","8","-encoding","UTF-8","-d",str(tmp),*map(str,files)],check=True)
        subprocess.run(["java","-cp",str(tmp),"com.phonei.app.TrainedKeywordParity",str(tmp/"fixture.bin")],check=True)
if __name__=="__main__":
    main()
