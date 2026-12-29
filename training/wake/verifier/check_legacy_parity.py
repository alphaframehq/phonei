#!/usr/bin/env python3
"""Verify the mathematical legacy comparator against the repository Java source.
Needs NumPy/SciPy, local Linux JDK compiler module, and synthetic WAVs only.
No encoder weights, Android runtime, network or user recordings.
"""
import argparse,ast,hashlib,math,shutil,subprocess,tempfile
from pathlib import Path
import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly
JAVA='''package com.phonei.app;
import java.nio.*; import java.nio.file.*;
public class LegacyParity {
 public static void main(String[] args) throws Exception {
  byte[] bytes=Files.readAllBytes(Path.of(args[0]));
  short[] pcm=new short[bytes.length/2];
  ByteBuffer in=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
  for(int i=0;i<pcm.length;i++)pcm[i]=in.getShort();
  float[] f=WakeFeatures.encode(pcm,pcm.length);
  if(f==null)throw new IllegalArgumentException("No encoded candidate");
  ByteBuffer out=ByteBuffer.allocate(f.length*4).order(ByteOrder.LITTLE_ENDIAN);
  for(float x:f)out.putFloat(x);
  Files.write(Path.of(args[1]),out.array());
 }
}
'''
def main():
    p=argparse.ArgumentParser();p.add_argument("--java-source",type=Path,required=True)
    p.add_argument("synthetic_wavs",type=Path,nargs="+");a=p.parse_args()
    tree=ast.parse((Path(__file__).parent/"evaluate_verifier.py").read_text())
    allowed={"RATE","FREQ","WINDOW","DFT"};nodes=[]
    for n in tree.body:
        if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id in allowed for t in n.targets):nodes.append(n)
        if isinstance(n,ast.FunctionDef) and n.name in ("rms","legacy_encode","legacy_distance"):nodes.append(n)
    scope={"np":np,"math":math,"RATE":16000,"FRAME":320,"STEPS":24,"BANDS":10}
    exec(compile(ast.Module(body=nodes,type_ignores=[]),"verifier_baseline","exec"),scope)
    with tempfile.TemporaryDirectory(prefix="phonei-legacy-parity-") as folder:
        root=Path(folder);source=root/"com/phonei/app";source.mkdir(parents=True)
        shutil.copyfile(a.java_source,source/"WakeFeatures.java");(source/"LegacyParity.java").write_text(JAVA)
        (root/"classes").mkdir()
        subprocess.run(["java","-m","jdk.compiler/com.sun.tools.javac.Main","-d",str(root/"classes"),
                        str(source/"WakeFeatures.java"),str(source/"LegacyParity.java")],check=True)
        print("Java source SHA256",hashlib.sha256(a.java_source.read_bytes()).hexdigest())
        for i,path in enumerate(a.synthetic_wavs):
            rate,raw=wavfile.read(path)
            if rate!=22050 or raw.dtype!=np.int16 or raw.ndim!=1:raise ValueError("Expected reviewed Piper PCM waveform")
            pcm=np.r_[np.zeros(4000),resample_poly(raw.astype(np.float32),320,441),np.zeros(5600)]
            pcm=np.clip(np.rint(pcm),-32768,32767).astype("<i2");src=root/f"p{i}.pcm";dst=root/f"p{i}.java.f32"
            pcm.tofile(src)
            subprocess.run(["java","-cp",str(root/"classes"),"com.phonei.app.LegacyParity",str(src),str(dst)],check=True)
            py=scope["legacy_encode"](pcm)[0];j=np.fromfile(dst,dtype="<f4")
            d=float(np.max(np.abs(py-j)))
            print("PCM SHA256",hashlib.sha256(pcm.tobytes()).hexdigest(),"max_abs",d)
            assert len(j)==241 and d<3e-6
if __name__=="__main__":main()
