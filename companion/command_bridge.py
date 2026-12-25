"""Explicit, temporary, same-user desktop viewer commands; no phone or shell."""
import ctypes
import hashlib
import hmac
import json
import os
import queue
import re
import secrets
import socket
import stat
import struct
import threading
import time
from pathlib import Path

VERSION=2
DURATION=15*60
MAX_MESSAGE=1024
TIMEOUT=2.0
MAX_REQUESTS=256
FRAME=struct.Struct(">I")
HEX32=re.compile(r"[0-9a-f]{32}\Z")
HEX64=re.compile(r"[0-9a-f]{64}\Z")
STATES={"idle","viewing","control","connecting","stopping"}


class BridgeError(RuntimeError):
    pass


def _path():
    if os.name=="nt":
        base=os.environ.get("LOCALAPPDATA")
        if not base:raise BridgeError("Pasta local indisponível")
        return Path(base)/"DotConnect"/"bridge-capability.dpapi"
    # Non-Windows is only supported for an isolated local test.
    base=os.environ.get("DOT_CONNECT_BRIDGE_TEST_DIR")
    if not base:raise BridgeError("Ponte disponível somente no Windows")
    return Path(base)/"bridge-capability.test"


def _plain_stat(path, directory=False):
    try:s=path.lstat()
    except OSError as exc:raise BridgeError("Descritor indisponível") from exc
    if stat.S_ISLNK(s.st_mode) or getattr(s,"st_file_attributes",0)&0x400:
        raise BridgeError("Caminho não permitido")
    if (directory and not stat.S_ISDIR(s.st_mode)) or (not directory and not stat.S_ISREG(s.st_mode)):
        raise BridgeError("Caminho não permitido")
    if os.name!="nt" and (s.st_uid!=os.getuid() or stat.S_IMODE(s.st_mode)&0o077):
        raise BridgeError("Permissões do descritor inválidas")
    return s


def _prepare_dir(path):
    path.parent.mkdir(mode=0o700,parents=True,exist_ok=True)
    _plain_stat(path.parent,True)


def _dpapi(data,protect):
    if os.name!="nt":return data
    from ctypes import wintypes
    class Blob(ctypes.Structure):
        _fields_=[("cbData",wintypes.DWORD),("pbData",ctypes.POINTER(ctypes.c_ubyte))]
    crypt=ctypes.WinDLL("crypt32",use_last_error=True)
    kernel=ctypes.WinDLL("kernel32",use_last_error=True)
    ptr=ctypes.POINTER(Blob)
    protect_fn=crypt.CryptProtectData
    protect_fn.argtypes=[ptr,wintypes.LPCWSTR,ptr,ctypes.c_void_p,ctypes.c_void_p,wintypes.DWORD,ptr]
    protect_fn.restype=wintypes.BOOL
    unprotect_fn=crypt.CryptUnprotectData
    unprotect_fn.argtypes=[ptr,ctypes.c_void_p,ptr,ctypes.c_void_p,ctypes.c_void_p,wintypes.DWORD,ptr]
    unprotect_fn.restype=wintypes.BOOL
    kernel.LocalFree.argtypes=[ctypes.c_void_p];kernel.LocalFree.restype=ctypes.c_void_p
    raw=(ctypes.c_ubyte*len(data)).from_buffer_copy(data)
    source=Blob(len(data),raw);dest=Blob()
    try:
        # Current user only; no CRYPTPROTECT_LOCAL_MACHINE and no interactive dialogs.
        fn=protect_fn if protect else unprotect_fn
        if not fn(ctypes.byref(source),None,None,None,None,1,ctypes.byref(dest)):
            raise BridgeError("Proteção do descritor indisponível")
        if dest.cbData>8192:raise BridgeError("Descritor inválido")
        return ctypes.string_at(dest.pbData,dest.cbData)
    finally:
        ctypes.memset(raw,0,len(data))
        if dest.pbData:
            ctypes.memset(dest.pbData,0,dest.cbData)
            kernel.LocalFree(ctypes.cast(dest.pbData,ctypes.c_void_p))


def _json(data):
    def unique(pairs):
        result={}
        for k,v in pairs:
            if k in result:raise ValueError("duplicate")
            result[k]=v
        return result
    return json.loads(data.decode("utf-8","strict"),object_pairs_hook=unique,
                      parse_constant=lambda _: (_ for _ in ()).throw(ValueError("constant")))


def _encoded(data):
    raw=json.dumps(data,ensure_ascii=True,separators=(",",":"),sort_keys=True,allow_nan=False).encode("ascii")
    if not 1<=len(raw)<=MAX_MESSAGE:raise BridgeError("Mensagem inválida")
    return raw


def _write_descriptor(path,data):
    _prepare_dir(path)
    encrypted=_dpapi(_encoded(data),True)
    flags=os.O_WRONLY|os.O_CREAT|os.O_EXCL|getattr(os,"O_BINARY",0)|getattr(os,"O_NOFOLLOW",0)
    fd=os.open(path,flags,0o600)
    try:
        with os.fdopen(fd,"wb") as f:
            fd=None
            f.write(encrypted);f.flush();os.fsync(f.fileno())
    except Exception:
        # This file was exclusively created by this activation.
        try:path.unlink()
        except OSError:pass
        raise
    finally:
        if fd is not None:os.close(fd)
    return hashlib.sha256(encrypted).digest()


def _read_descriptor_file(path):
    _plain_stat(path.parent,True)
    _plain_stat(path)
    flags=os.O_RDONLY|getattr(os,"O_BINARY",0)|getattr(os,"O_NOFOLLOW",0)
    fd=os.open(path,flags)
    with os.fdopen(fd,"rb") as f:
        s=os.fstat(f.fileno())
        if not stat.S_ISREG(s.st_mode) or s.st_size>8192 or (os.name!="nt" and (s.st_uid!=os.getuid() or stat.S_IMODE(s.st_mode)&0o077)):
            raise BridgeError("Descritor inválido")
        data=f.read(8193)
    if not 1<=len(data)<=8192:raise BridgeError("Descritor inválido")
    return data


def read_descriptor():
    try:data=_json(_dpapi(_read_descriptor_file(_path()),False))
    except Exception as exc:raise BridgeError("Ponte indisponível ou descritor inválido") from exc
    if (not isinstance(data,dict) or set(data)!={"v","port","token","instance","expires"}
            or type(data["v"]) is not int or data["v"]!=VERSION
            or type(data["port"]) is not int or not 1<=data["port"]<=65535
            or not isinstance(data["token"],str) or not HEX64.fullmatch(data["token"])
            or not isinstance(data["instance"],str) or not HEX32.fullmatch(data["instance"])
            or type(data["expires"]) is not int or data["expires"]<=time.time()):
        raise BridgeError("Ponte indisponível ou expirada")
    return data


def _read_exact(sock,n,deadline):
    b=bytearray()
    while len(b)<n:
        left=deadline-time.monotonic()
        if left<=0:raise TimeoutError()
        sock.settimeout(left)
        data=sock.recv(n-len(b))
        if not data:raise EOFError()
        b.extend(data)
    if deadline<=time.monotonic():raise TimeoutError()
    return bytes(b)


def _receive(sock,deadline):
    size=FRAME.unpack(_read_exact(sock,4,deadline))[0]
    if not 1<=size<=MAX_MESSAGE:raise BridgeError("Mensagem inválida")
    return _json(_read_exact(sock,size,deadline))


def _send(sock,data,deadline):
    raw=_encoded(data)
    left=deadline-time.monotonic()
    if left<=0:raise TimeoutError()
    sock.settimeout(left)
    sock.sendall(FRAME.pack(len(raw))+raw)


def _command(command,value):
    if command in ("status","stop") and value is None:return
    if command=="fullscreen" and value in ("on","off"):return
    raise BridgeError("Comando inválido")


def _safe_result(command,result):
    if not isinstance(result,dict):raise BridgeError("Resposta inválida")
    if command=="status":
        if set(result)!={"state","fullscreen"} or result["state"] not in STATES or type(result["fullscreen"]) is not bool:
            raise BridgeError("Resposta inválida")
    elif command=="fullscreen":
        if set(result)!={"fullscreen"} or type(result["fullscreen"]) is not bool:raise BridgeError("Resposta inválida")
    elif command=="stop":
        if set(result)!={"stop_requested"} or result["stop_requested"] is not True:raise BridgeError("Resposta inválida")
    return result


REQUEST_FIELDS={"v","instance","id","command","value"}
REPLY_FIELDS=REQUEST_FIELDS|{"ok","result"}
REQUEST_DOMAIN=b"DotConnect/local-bridge/request/v2\0"
REPLY_DOMAIN=b"DotConnect/local-bridge/response/v2\0"


def _mac(token,domain,body):
    # Canonical ASCII JSON: sorted keys, no whitespace, no NaN, exact schema.
    return hmac.new(bytes.fromhex(token),domain+_encoded(body),hashlib.sha256).hexdigest()


def _signed(token,domain,body):
    return {**body,"mac":_mac(token,domain,body)}


def _verify(token,domain,msg,fields):
    if not isinstance(msg,dict) or set(msg)!=fields|{"mac"}:
        raise BridgeError("Recusado")
    supplied=msg["mac"]
    if not isinstance(supplied,str) or not HEX64.fullmatch(supplied):
        raise BridgeError("Recusado")
    body={k:msg[k] for k in fields}
    if not hmac.compare_digest(supplied,_mac(token,domain,body)):
        raise BridgeError("Recusado")
    return body


def request(command,value=None):
    _command(command,value)
    desc=read_descriptor()
    body={"v":VERSION,"instance":desc["instance"],"id":secrets.token_hex(16),
          "command":command,"value":value}
    deadline=time.monotonic()+TIMEOUT
    with socket.create_connection(("127.0.0.1",desc["port"]),timeout=TIMEOUT) as sock:
        # The capability never crosses the transport; only its request MAC.
        _send(sock,_signed(desc["token"],REQUEST_DOMAIN,body),deadline)
        message=_receive(sock,deadline)
    reply=_verify(desc["token"],REPLY_DOMAIN,message,REPLY_FIELDS)
    if (type(reply["v"]) is not int or reply["v"]!=VERSION or
            any(reply[k]!=body[k] for k in REQUEST_FIELDS) or reply["ok"] is not True):
        raise BridgeError("Comando recusado ou ponte indisponível")
    return _safe_result(command,reply["result"])


class _Activation:
    def __init__(self,listener,descriptor,path,digest,deadline):
        self.listener=listener;self.descriptor=descriptor;self.path=path;self.digest=digest
        self.deadline=deadline;self.revoked=threading.Event()
        self.lock=threading.RLock();self.client=None
        self.pending=queue.Queue(maxsize=1);self.seen=set()
        self.thread=threading.Thread(target=self.run,daemon=True)

    def valid(self):
        return not self.revoked.is_set() and time.monotonic()<self.deadline

    def revoke(self,close_client=True):
        with self.lock:
            self.revoked.set()
            for sock in (self.listener,self.client if close_client else None):
                if sock is not None:
                    try:sock.shutdown(socket.SHUT_RDWR)
                    except OSError:pass
                    try:sock.close()
                    except OSError:pass
            # Delete only the descriptor created by this activation, not a replacement.
            try:
                if hmac.compare_digest(hashlib.sha256(_read_descriptor_file(self.path)).digest(),self.digest):
                    self.path.unlink()
            except (OSError,BridgeError):pass

    def authenticate(self,msg):
        body=_verify(self.descriptor["token"],REQUEST_DOMAIN,msg,REQUEST_FIELDS)
        if (type(body["v"]) is not int or body["v"]!=VERSION or not self.valid()
                or not isinstance(body["instance"],str) or not HEX32.fullmatch(body["instance"])
                or not hmac.compare_digest(body["instance"],self.descriptor["instance"])
                or not isinstance(body["id"],str) or not HEX32.fullmatch(body["id"])
                or body["id"] in self.seen or len(self.seen)>=MAX_REQUESTS):
            raise BridgeError("Recusado")
        _command(body["command"],body["value"])
        self.seen.add(body["id"])
        return body

    def run(self):
        try:
            while self.valid():
                self.listener.settimeout(min(.2,max(.001,self.deadline-time.monotonic())))
                try:client,peer=self.listener.accept()
                except socket.timeout:continue
                with client:
                    with self.lock:
                        if not self.valid():break
                        self.client=client
                    deadline=min(self.deadline,time.monotonic()+TIMEOUT)
                    try:
                        if peer[0]!="127.0.0.1":raise BridgeError("Recusado")
                        msg=_receive(client,deadline)
                        msg=self.authenticate(msg)
                        result=queue.Queue(maxsize=1)
                        job=(msg["command"],msg["value"],deadline,result)
                        self.pending.put_nowait(job)
                        try:reply=result.get(timeout=max(.001,deadline-time.monotonic()))
                        except queue.Empty:raise TimeoutError()
                        # Terminal stop revokes before returning its final bounded ACK.
                        if reply is not None:
                            response={**msg,"ok":True,"result":reply}
                            _send(client,_signed(self.descriptor["token"],REPLY_DOMAIN,response),deadline)
                    except Exception:
                        # Invalid auth, replay, malformed input and expired work receive no data.
                        pass
                    finally:
                        with self.lock:self.client=None
        except Exception:pass
        finally:self.revoke()


class Bridge:
    def __init__(self):
        self._activation=None

    def start(self):
        if self._activation is not None and self._activation.thread.is_alive():
            raise BridgeError("Ponte já ativa ou encerrando")
        path=_path();listener=socket.socket(socket.AF_INET,socket.SOCK_STREAM)
        try:
            listener.bind(("127.0.0.1",0));listener.listen(1)
            descriptor={"v":VERSION,"port":listener.getsockname()[1],"token":secrets.token_hex(32),
                        "instance":secrets.token_hex(16),"expires":int(time.time()+DURATION)}
            deadline=time.monotonic()+DURATION
            digest=_write_descriptor(path,descriptor)
            activation=_Activation(listener,descriptor,path,digest,deadline)
            self._activation=activation
            try:activation.thread.start()
            except RuntimeError:activation.revoke();raise
        except Exception as exc:
            listener.close()
            raise BridgeError("Ponte indisponível; verifique se outra instância está ativa") from exc
        return True

    def active(self):
        return self._activation is not None and self._activation.valid()

    def remaining(self):
        return max(0,int(self._activation.deadline-time.monotonic())) if self.active() else 0

    def poll(self,handler):
        a=self._activation
        if a is None:return
        if not a.valid():
            a.revoke();return
        try:command,value,deadline,result=a.pending.get_nowait()
        except queue.Empty:return
        # Serializes the final authorization gate with revocation. The handler must
        # be a short owner-UI-thread operation, never a blocking network action.
        with a.lock:
            if not a.valid() or a is not self._activation or deadline<=time.monotonic():
                result.put_nowait(None);return
            # Worker is waiting for this result and cannot accept another request.
            # Revoke immediately after the terminal handler, even on failure.
            try:reply=_safe_result(command,handler(command,value))
            except Exception:reply=None
            finally:
                if command=="stop":a.revoke(close_client=False)
            if command!="stop" and (not a.valid() or a is not self._activation):reply=None
            result.put_nowait(reply)

    def close(self):
        if self._activation is not None:self._activation.revoke()
