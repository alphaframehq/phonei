#!/usr/bin/env python3
"""Isolated emulator-only synthetic microphone fixture; no host microphone or audio files."""
import argparse, math, os, re, struct, subprocess, sys, tempfile, time
from pathlib import Path

RATE=16000
FRAME_MS=30
FRAME_SAMPLES=RATE*FRAME_MS//1000
PACKAGE="com.phonei.app.dev"

def frame(index):
    """Deterministic bounded non-speech PCM; never a recording or target wake phrase."""
    state=(0x71A5D9B3 ^ (index*0x9E3779B1))&0xffffffff
    samples=[]
    for i in range(FRAME_SAMPLES):
        state=(1664525*state+1013904223)&0xffffffff
        t=(index*FRAME_SAMPLES+i)/RATE
        value=round(420*math.sin(2*math.pi*247*t)+((state>>20)&255)-128)
        samples.append(value if value else 1)
    return struct.pack("<"+str(FRAME_SAMPLES)+"h",*samples)

def parse_discovery(path,serial):
    if not re.fullmatch(r"emulator-\d{4,5}",serial):
        raise ValueError("Serial must be a local emulator")
    # Caller provides exactly the SDK-owned running-emulator discovery file.
    expected_port=serial[len("emulator-"):]
    match=re.fullmatch(r"pid_(\d+)(?:_info)?\.ini",path.name)
    if path.is_symlink() or not path.is_file() or not match:
        raise ValueError("Expected a local emulator SDK discovery file")
    os.kill(int(match.group(1)),0)  # discovery must refer to a living same-host process
    stat=path.stat()
    if stat.st_uid!=os.getuid() or stat.st_size>65536 or (stat.st_mode&0o022):
        raise ValueError("Untrusted discovery file owner/mode")
    values={}
    for line in path.read_text(encoding="utf-8").splitlines():
        if "=" in line:
            k,v=line.split("=",1)
            if k in {"port.serial","grpc.port","grpc.token"}:
                if k in values:raise ValueError("Duplicate discovery key")
                values[k]=v.strip()
    if values.get("port.serial")!=expected_port:
        raise ValueError("Discovery device does not match requested serial")
    port=int(values.get("grpc.port","0"))
    token=values.get("grpc.token","")
    if not 1024<=port<=65535 or len(token)<12 or len(token)>4096 or re.search(r"\s",token):
        raise ValueError("Authenticated local gRPC token/port unavailable; do not disable security")
    return port,token

def check_emulator(serial):
    rows=subprocess.check_output(["adb","devices"],text=True,timeout=10).splitlines()[1:]
    devices=[r.split()[0] for r in rows if len(r.split())>=2 and r.split()[1]=="device"]
    if devices != [serial]:
        raise ValueError("Exactly one connected, designated emulator is required")
    qemu=[subprocess.check_output(["adb","-s",serial,"shell","getprop",name],text=True,timeout=10).strip()
          for name in ("ro.kernel.qemu","ro.boot.qemu")]
    if "1" not in qemu:
        raise ValueError("QEMU virtual-device check failed")
    installed=subprocess.check_output(["adb","-s",serial,"shell","pm","path",PACKAGE],text=True,timeout=10)
    if not installed.startswith("package:"):
        raise ValueError("Expected development test package")

def packets(pb,seconds):
    fmt=pb.AudioFormat(format=pb.AudioFormat.AUD_FMT_S16,channels=pb.AudioFormat.Mono,
        samplingRate=RATE,mode=pb.AudioFormat.MODE_REAL_TIME)
    start=time.monotonic()
    end=start+seconds
    i=0
    while time.monotonic()<end:
        yield pb.AudioPacket(format=fmt,audio=frame(i))
        i+=1
        delay=start+i*FRAME_MS/1000-time.monotonic()
        if delay>0:time.sleep(delay)

def self_test():
    raw=frame(0);assert len(raw)==2*FRAME_SAMPLES
    samples=struct.unpack("<"+str(FRAME_SAMPLES)+"h",raw)
    assert all(-600<=x<=600 and x!=0 for x in samples)
    assert frame(0)==raw and frame(1)!=raw
    with tempfile.TemporaryDirectory(prefix="phonei-synth-fixture-") as tmp:
        path=Path(tmp)/("pid_"+str(os.getpid())+".ini")
        path.write_text("port.serial=5554\ngrpc.port=8554\ngrpc.token=fixture_token_only\n",encoding="utf-8")
        path.chmod(0o600)
        assert parse_discovery(path,"emulator-5554")==(8554,"fixture_token_only")
        for serial in ("emulator-5556","physical-phone"):
            try:parse_discovery(path,serial);raise AssertionError("wrong device accepted")
            except ValueError:pass
        path.write_text("port.serial=5554\ngrpc.port=8554\n",encoding="utf-8")
        try:parse_discovery(path,"emulator-5554");raise AssertionError("unauthenticated endpoint accepted")
        except ValueError:pass
    print("SYNTHETIC_EMULATOR_AUDIO_SELF_TEST_PASS frames=480 samples=PCM16 no_file_or_host_input auth_guard_verified")

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--self-test",action="store_true")
    p.add_argument("--serial")
    p.add_argument("--discovery",type=Path)
    p.add_argument("--seconds",type=int,default=90)
    args=p.parse_args()
    if args.self_test:self_test();return
    if os.getenv("PHONEI_SYNTHETIC_EMULATOR_AUDIO")!="1" or not args.serial or not args.discovery or not 5<=args.seconds<=120:
        p.error("Explicit isolated emulator fixture consent, serial/discovery, and bounded 5–120 seconds required")
    if os.getenv("ANDROID_SERIAL") not in (None,"",args.serial):
        p.error("ANDROID_SERIAL does not match the designated local emulator")
    try:
        check_emulator(args.serial)
        port,token=parse_discovery(args.discovery,args.serial)
        # Bindings must be generated from the exact installed Android emulator SDK proto.
        import grpc
        import emulator_controller_pb2 as pb
        from emulator_controller_pb2_grpc import EmulatorControllerStub
        # Local loopback only; never launch an insecure -grpc server or transmit tokens externally.
        with grpc.insecure_channel("127.0.0.1:"+str(port)) as channel:
            grpc.channel_ready_future(channel).result(timeout=8)
            stub=EmulatorControllerStub(channel)
            print("SYNTHETIC_EMULATOR_AUDIO_CHANNEL_READY",flush=True)
            stub.injectAudio(packets(pb,args.seconds),metadata=(("authorization","Bearer "+token),),timeout=args.seconds+15)
        print("SYNTHETIC_EMULATOR_AUDIO_COMPLETED",flush=True)
    except Exception as exc:
        # Do not echo arbitrary exception/request contents, token or data.
        code=getattr(exc.code(),"name",type(exc).__name__) if hasattr(exc,"code") and callable(exc.code) else type(exc).__name__
        print("SYNTHETIC_EMULATOR_AUDIO_UNAVAILABLE "+str(code),file=sys.stderr,flush=True)
        raise SystemExit(2)
if __name__=="__main__":
    main()
