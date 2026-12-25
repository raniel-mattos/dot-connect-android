"""Bounded v3 AVC receiver, one decoder per GOP, no media storage."""
import atexit
import hashlib
import hmac
import os
import platform
import shutil
import sys
import tempfile
import time
import struct
import re
import zipfile
import threading
from pathlib import Path

MAGIC = b"DCV3"
CONFIG, KEY, DELTA, HEARTBEAT = 1, 2, 3, 4
HEADER = struct.Struct(">BIQ")
MAX_FRAME = 1024 * 1024
MAX_CONFIG = 64 * 1024
MAX_SIDE = 1920
MAX_PIXELS = 1920 * 1088
MAX_NALS = 256
MAX_PTS = 901_000_000 # finite consent session bound, microseconds
MAX_PTS_UNLIMITED = 9_007_199_254_740_991 # exact integer range

def pts_limit(mode):
    if type(mode) is not int or mode not in (0,1):raise ValueError("modo de duração inválido")
    return MAX_PTS_UNLIMITED if mode==1 else MAX_PTS
WHEELS = {
    "win32": ("av-19.1.0-cp312-abi3-win_amd64.whl", "08f65c244f6101d295d0562d7fccec842322c6835559054408d5a07a47b85bd7"),
    "linux": ("av-19.1.0-cp312-abi3-manylinux_2_28_x86_64.whl", "11b038fd6a842030fb7d2bc9bb43c1fe3fe57009f98fe7c9ac9a5c26e1c4c190"),
}
AV = None
AV_LOCK = threading.Lock()
_START = re.compile(rb"\x00\x00\x01|\x00\x00\x00\x01")

def _load_av():
    """Import only hash-pinned native wheel extracted to a private temporary dir."""
    global AV
    with AV_LOCK:
        if AV is not None: return AV
        if sys.version_info < (3,12) or platform.machine().lower() not in ("amd64","x86_64") or sys.platform not in WHEELS:
            raise RuntimeError("Python/arquitetura incompatível com decoder H.264")
        name,digest = WHEELS[sys.platform]
        base = Path(__file__).resolve().parent
        wheel = next((p for p in (base/"vendor"/name,base.parent/"deps"/name) if p.is_file()),None)
        if wheel is None or hashlib.sha256(wheel.read_bytes()).hexdigest()!=digest:
            raise RuntimeError("Decoder H.264 ausente ou inválido")
        if "av" in sys.modules:
            raise RuntimeError("Decoder externo já carregado")
        temp=Path(tempfile.mkdtemp(prefix="dot-av-dependency-"))
        try:
            with zipfile.ZipFile(wheel) as z:
                for info in z.infolist():
                    p=Path(info.filename)
                    if p.is_absolute() or ".." in p.parts or "\\" in info.filename or ":" in info.filename:
                        raise RuntimeError("Wheel inválido")
                z.extractall(temp)
            sys.path.insert(0,str(temp))
            import av
            if av.__version__!="19.1.0" or not Path(av.__file__).resolve().is_relative_to(temp.resolve()):
                raise RuntimeError("Origem de decoder inválida")
            av.logging.set_level(None)
            # Disable FFmpeg output, including native decoder diagnostic packets.
            av.logging.set_libav_level(-8)
            AV=av
        except Exception:
            shutil.rmtree(temp, ignore_errors=True)
            raise
        # Contains only the verified executable dependency, never media or pairing data.
        atexit.register(shutil.rmtree,temp,ignore_errors=True)
        return AV

def receive_exact(sock,count,deadline):
    chunks=bytearray()
    while len(chunks)<count:
        remaining=deadline-time.monotonic()
        if remaining<=0: raise TimeoutError("timeout")
        sock.settimeout(min(5,remaining))
        data=sock.recv(count-len(chunks))
        if not data: raise EOFError("disconnected")
        chunks.extend(data)
    if deadline<=time.monotonic():raise TimeoutError("timeout")
    return bytes(chunks)

def pair(sock,token,deadline,mode=0):
    pts_limit(mode)
    if receive_exact(sock,4,deadline)!=MAGIC:
        raise PermissionError("versão incompatível")
    supplied=receive_exact(sock,64,deadline)
    if not token or not hmac.compare_digest(supplied,token.encode("ascii")):
        raise PermissionError("wrong one-time token")
    supplied_mode=receive_exact(sock,1,deadline)
    if supplied_mode != bytes((mode,)):
        raise PermissionError("modo de duração incompatível")
    remaining=deadline-time.monotonic()
    if remaining<=0:raise TimeoutError("pareamento expirado")
    sock.settimeout(min(5,remaining))
    sock.sendall(b"\x01")

def receive_record(sock,deadline,mode=0):
    limit=pts_limit(mode)
    kind,size,pts=HEADER.unpack(receive_exact(sock,HEADER.size,deadline))
    if kind==HEARTBEAT:
        if size or pts: raise ValueError("heartbeat inválido")
    elif kind==CONFIG:
        if not 1<=size<=MAX_CONFIG or pts: raise ValueError("config inválida")
    elif kind in (KEY,DELTA):
        if not 1<=size<=MAX_FRAME or pts>limit: raise ValueError("quadro inválido")
    else:
        raise ValueError("tipo inválido")
    return kind,pts,receive_exact(sock,size,deadline)

def split_nals(payload):
    if not payload or not payload.startswith((b"\x00\x00\x01",b"\x00\x00\x00\x01")):
        raise ValueError("Annex B obrigatório")
    result=[]
    prev=None
    for m in _START.finditer(payload):
        if len(result)>=MAX_NALS: raise ValueError("NALs demais")
        if prev is not None:
            nal=payload[prev:m.start()].rstrip(b"\x00")
            if not nal: raise ValueError("NAL vazio")
            result.append(nal)
        prev=m.end()
    if prev is None: raise ValueError("NAL ausente")
    nal=payload[prev:].rstrip(b"\x00")
    if not nal: raise ValueError("NAL vazio")
    result.append(nal)
    if len(result)>MAX_NALS: raise ValueError("NALs demais")
    if any((n[0]&0x80) or not 1<=(n[0]&31)<=12 for n in result):
        raise ValueError("NAL inválido")
    return result

class Bits:
    def __init__(self,data): self.data=data;self.pos=0
    def read(self,n):
        if n<0 or n>32 or self.pos+n>len(self.data)*8: raise ValueError("SPS truncado")
        value=0
        for _ in range(n):
            value=(value<<1)|((self.data[self.pos//8]>>(7-self.pos%8))&1);self.pos+=1
        return value
    def ue(self):
        zeros=0
        while self.read(1)==0:
            zeros+=1
            if zeros>24: raise ValueError("SPS valor inválido")
        return (1<<zeros)-1+self.read(zeros)
    def se(self):
        u=self.ue();return (u+1)//2 if u%2 else -u//2

def sps_dimensions(nal):
    if len(nal)>4096 or (nal[0]&31)!=7: raise ValueError("SPS inválido")
    # Emulation prevention bytes occur only after 00 00. They are not start codes.
    rbsp=bytearray()
    zeros=0
    src=nal[1:]
    for i,b in enumerate(src):
        if zeros==2:
            if b==3:
                if i+1>=len(src) or src[i+1]>3:raise ValueError("SPS prevenção inválida")
                zeros=0
                continue
            if b<3:raise ValueError("SPS escape ausente")
        rbsp.append(b)
        zeros=zeros+1 if b==0 else 0
    r=Bits(rbsp)
    profile=r.read(8);r.read(8);r.read(8);r.ue()
    if profile not in (66,77,88,44,83,86,100,110,118,122,128,134,135,138,139,144,244):raise ValueError("perfil SPS inválido")
    chroma=1;separate=0
    if profile in (44,83,86,100,110,118,122,128,134,135,138,139,144,244):
        chroma=r.ue()
        if chroma>3: raise ValueError("SPS chroma inválido")
        if chroma==3:separate=r.read(1)
        if r.ue()>0 or r.ue()>0: raise ValueError("SPS profundidade não suportada")
        r.read(1)
        if r.read(1):
            for i in range(8 if chroma!=3 else 12):
                if r.read(1):
                    last=next_scale=8
                    for _ in range(16 if i<6 else 64):
                        if next_scale:next_scale=(last+r.se()+256)%256
                        last=next_scale or last
    if r.ue()>12: raise ValueError("SPS log2 inválido")
    poc=r.ue()
    if poc==0:
        if r.ue()>12: raise ValueError("SPS POC inválido")
    elif poc==1:
        r.read(1);r.se();r.se()
        count=r.ue()
        if count>255:raise ValueError("SPS POC inválido")
        for _ in range(count):r.se()
    elif poc!=2:raise ValueError("SPS POC inválido")
    if r.ue()>16:raise ValueError("SPS referências demais")
    r.read(1)
    w=(r.ue()+1)*16
    h_map=(r.ue()+1)*16
    progressive=r.read(1)
    h=h_map*(2-progressive)
    if not progressive:raise ValueError("vídeo entrelaçado não suportado")
    r.read(1) # direct_8x8_inference_flag
    if not 16<=w<=MAX_SIDE or not 16<=h<=MAX_SIDE or w*h>MAX_PIXELS:
        raise ValueError("dimensão AVC inválida")
    if r.read(1):
        left,right,top,bottom=(r.ue(),r.ue(),r.ue(),r.ue())
        c=0 if separate else chroma
        subw=2 if c in (1,2) else 1
        subh=2 if c==1 else 1
        cw=w-subw*(left+right)
        ch=h-subh*(top+bottom)
        if cw<1 or ch<1:raise ValueError("crop inválido")
        return cw,ch
    return w,h

class Decoder:
    def __init__(self,av=None,mode=0):
        self.max_pts=pts_limit(mode)
        self.av=av if av is not None else _load_av()
        self.config=None
        self.config_nals=frozenset()
        self.context=None
        self.waiting_key=True
        self.last_pts=-1
        self.last_dimensions=None

    def clear(self):
        self.context=None
        self.config=None
        self.config_nals=frozenset()
        self.waiting_key=True

    def process(self,kind,pts,data):
        if kind==HEARTBEAT:
            if pts or data:raise ValueError("heartbeat inválido")
            return None
        if not 1<=len(data)<=MAX_FRAME:raise ValueError("tamanho inválido")
        nals=split_nals(data)
        types=[nal[0]&31 for nal in nals]
        if kind==CONFIG:
            if not 1<=len(data)<=MAX_CONFIG or pts or any(t not in (7,8) for t in types) or 7 not in types or 8 not in types:
                raise ValueError("SPS/PPS obrigatório")
            for n,t in zip(nals,types):
                if t==7:sps_dimensions(n)
                elif len(n)>4096:raise ValueError("PPS inválido")
            self.context=None
            self.config=bytes(data)
            self.config_nals=frozenset(nals)
            self.waiting_key=True
            return None
        if kind not in (KEY,DELTA) or not self.config or pts<=self.last_pts or pts>self.max_pts:
            raise ValueError("sequência AVC inválida")
        # Parameter sets can accompany a keyframe but may not modify the validated config.
        if any(t in (7,8) and n not in self.config_nals for n,t in zip(nals,types)):
            raise ValueError("config reconfigurada sem record CONFIG")
        if kind==KEY:
            if not 5 in types or any(t in (1,2,3,4) for t in types):
                raise ValueError("IDR inválido")
            self.context=self.av.CodecContext.create("h264","r")
            self.context.thread_count=1
            self.context.options={"flags":"low_delay"}
            payload=self.config+data
            self.waiting_key=False
        elif self.waiting_key or self.context is None or 5 in types or 1 not in types or any(t in (2,3,4,7,8) for t in types):
            raise ValueError("delta sem IDR")
        else:
            payload=data
        self.last_pts=pts
        frames=self.context.decode(self.av.Packet(payload))
        if len(frames)>1:raise ValueError("mais de uma imagem por record")
        if not frames:return None
        frame=frames[0]
        w,h=frame.width,frame.height
        if not 1<=w<=MAX_SIDE or not 1<=h<=MAX_SIDE or w*h>MAX_PIXELS:
            raise ValueError("dimensão decodificada inválida")
        rgb=frame.reformat(format="rgb24")
        plane=rgb.planes[0]
        stride=plane.line_size
        if stride<w*3 or stride>MAX_SIDE*3+512:raise ValueError("stride inválido")
        if not stride*h<=plane.buffer_size<=stride*h+4096:raise ValueError("buffer RGB inválido")
        raw=bytes(plane)
        if len(raw)<stride*h: raise ValueError("buffer inválido")
        pixels=raw if stride==w*3 and len(raw)==w*h*3 else b"".join(raw[y*stride:y*stride+w*3] for y in range(h))
        # Tk native PPM operates in memory; no PIL/numpy, no image files.
        return f"P6\n{w} {h}\n255\n".encode("ascii")+pixels
