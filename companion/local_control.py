"""Owner-initiated local scrcpy session. No phone shell, pairing, reconnect or relay API."""
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
import csv
import hashlib
import ipaddress
import os
import re
import stat
import socket
import subprocess
import sys
import threading
import time
import zipfile

VERSION="5.2"
ARCHIVE="scrcpy-win64-v5.2.zip"
ARCHIVE_SHA256="f5f70ed1f7fa09577f1b6d79743623bfd52f325c5e4d3c37eec6771d8234e0fa"
ENGINE_FOLDER="scrcpy-win64-v5.2"
EXTRACT_FOLDER="scrcpy-5.2-local"
EXPECTED_MODELS={"infinix_x6852","x6852"}  # Model family, not device ID or stored endpoint.
PRIVATE_NETS=tuple(ipaddress.ip_network(n) for n in ("10.0.0.0/8","172.16.0.0/12","192.168.0.0/16"))
QUALITY={720:"1500000",960:"2500000",1080:"3500000"}
FPS={15,20}
WINDOW_TITLE="Dot Connect - Controle local (X6852)"

class ControlError(RuntimeError):
    """Only fixed, user-safe diagnostics; never include subprocess output/secrets."""

@dataclass(frozen=True)
class Device:
    serial:str
    model:str
    @property
    def label(self):return self.model.replace("_"," ")+" • "+self.serial

def private_endpoint(serial):
    if not isinstance(serial,str) or len(serial)>21:return False
    match=re.fullmatch(r"(\d{1,3}(?:\.\d{1,3}){3}):([1-9][0-9]{0,4})",serial)
    if not match:return False
    try:ip=ipaddress.IPv4Address(match.group(1));port=int(match.group(2))
    except ValueError:return False
    return any(ip in net for net in PRIVATE_NETS) and 1024<=port<=65535 and port!=5555

def recognized(device):
    return isinstance(device,Device) and isinstance(device.model,str) and private_endpoint(device.serial) and device.model.lower() in EXPECTED_MODELS

def parse_devices(output):
    """Only literal private wireless endpoint in exact authorized state; ignore mDNS/USB aliases."""
    if not isinstance(output,str) or len(output)>200000:raise ControlError("Lista de dispositivos inválida.")
    rows=output.splitlines()
    if not any(line.strip()=="List of devices attached" for line in rows):raise ControlError("Lista ADB indisponível.")
    found={};invalid=set();seen_header=False
    for line in rows:
        if line.strip()=="List of devices attached":seen_header=True;continue
        if not seen_header:continue
        parts=line.split()
        if not parts or not private_endpoint(parts[0]):continue
        serial=parts[0]
        models=[p[6:] for p in parts[2:] if p.startswith("model:")]
        if len(parts)<2 or parts[1]!="device" or len(models)!=1:
            invalid.add(serial);continue
        candidate=Device(serial,models[0])
        if not recognized(candidate) or serial in found and found[serial]!=candidate:
            invalid.add(serial);continue
        found[serial]=candidate
    return tuple(found[k] for k in sorted(found) if k not in invalid)

def _digest(fileobj):
    h=hashlib.sha256()
    while True:
        chunk=fileobj.read(1024*1024)
        if not chunk:break
        h.update(chunk)
    return h.hexdigest()

def _linked(path):
    return path.is_symlink() or getattr(os.path,"isjunction",lambda _p:False)(path)

def _verify_archive(archive,engine,expected_hash):
    """Validate original ZIP and every installed file, reject extras and links/DLL planting."""
    try:
        if not archive.is_file() or _linked(archive) or archive.stat().st_size>128*1024*1024:
            raise ControlError("ZIP oficial scrcpy 5.2 não encontrado ou inválido.")
        with archive.open("rb") as f:
            if _digest(f)!=expected_hash:raise ControlError("O ZIP scrcpy não corresponde ao SHA-256 oficial.")
        if not engine.is_dir() or _linked(engine) or _linked(engine.parent):raise ControlError("Pasta oficial do scrcpy indisponível.")
        expected={}
        with zipfile.ZipFile(archive) as z:
            for info in z.infolist():
                if "\\" in info.filename or ":" in info.filename or info.filename.startswith("/"):
                    raise ControlError("ZIP scrcpy inválido.")
                parts=PurePosixPath(info.filename).parts
                if not parts or parts[0]!=ENGINE_FOLDER or any(p in ("..",".") for p in parts) or stat.S_ISLNK(info.external_attr>>16):
                    raise ControlError("ZIP scrcpy inválido.")
                if info.is_dir():continue
                relative=PurePosixPath(*parts[1:]).as_posix()
                if not relative or relative in expected or info.file_size>128*1024*1024:raise ControlError("ZIP scrcpy inválido.")
                with z.open(info) as f:expected[relative]=_digest(f)
        if not {"scrcpy.exe","adb.exe","scrcpy-server"}.issubset(expected):raise ControlError("Componentes oficiais ausentes.")
        installed={}
        root=engine.resolve(strict=True)
        for item in engine.rglob("*"):
            if _linked(item):raise ControlError("A pasta do scrcpy contém um vínculo não permitido.")
            if item.is_dir():continue
            if not item.is_file() or not item.resolve(strict=True).is_relative_to(root):raise ControlError("Componente scrcpy inválido.")
            rel=item.relative_to(engine).as_posix()
            if rel not in expected:raise ControlError("Há arquivos adicionais na pasta oficial do scrcpy.")
            if item.stat().st_size>128*1024*1024:raise ControlError("Componente scrcpy inválido.")
            with item.open("rb") as f:installed[rel]=_digest(f)
        if installed!=expected:raise ControlError("Os arquivos extraídos não correspondem ao ZIP oficial.")
        return root
    except ControlError:raise
    except (OSError,ValueError,RuntimeError,zipfile.BadZipFile):raise ControlError("Não foi possível verificar a instalação oficial do scrcpy.") from None

def verify_install(home):
    downloads=Path(home)/"Downloads"
    return _verify_archive(downloads/ARCHIVE,downloads/EXTRACT_FOLDER/ENGINE_FOLDER,ARCHIVE_SHA256)

def local_env(engine):
    # Don't inherit ADB_SERVER_SOCKET/ANDROID_SERIAL/ADB_VENDOR_KEYS/SCRCPY_SERVER_PATH or user PATH.
    allowed={"SYSTEMROOT","WINDIR","TEMP","TMP","USERPROFILE","APPDATA","LOCALAPPDATA","HOME","HOMEDRIVE","HOMEPATH","USERNAME","PROCESSOR_ARCHITECTURE","SYSTEMDRIVE","COMSPEC"}
    env={k:v for k,v in os.environ.items() if k.upper() in allowed}
    windows=Path(os.environ.get("SystemRoot",r"C:\Windows"))
    env["PATH"]=os.pathsep.join((str(engine),str(windows/"System32"),str(windows)))
    env["ADB"]=str(engine/"adb.exe")
    env["ADB_SERVER_SOCKET"]="tcp:127.0.0.1:5037"
    env["ADB_MDNS_AUTO_CONNECT"]="0"
    env["SCRCPY_SERVER_PATH"]=str(engine/"scrcpy-server")
    return env

def control_args(engine,device,size,fps,confirmed,keyboard=False):
    if confirmed is not True or not recognized(device):raise ControlError("Selecione e autorize o dispositivo local explicitamente.")
    if type(size) is not int or size not in QUALITY or type(fps) is not int or fps not in FPS or type(keyboard) is not bool:
        raise ControlError("Qualidade, taxa de quadros ou entrada inválida.")
    # Manual pointer and optional explicitly selected keyboard; no arbitrary input API. Official window retains its own shortcuts.
    return [str(engine/"scrcpy.exe"),"--serial="+device.serial,"--window-title="+WINDOW_TITLE,
            "--video-codec=h264","--max-size="+str(size),"--max-fps="+str(fps),"--video-bit-rate="+QUALITY[size],
            "--no-audio","--no-clipboard-autosync","--keyboard="+("sdk" if keyboard else "disabled"),"--mouse=sdk","--gamepad=disabled","--no-power-on"]


def _recv_exact(sock,count,deadline):
    data=bytearray()
    while len(data)<count:
        remaining=deadline-time.monotonic()
        if remaining<=0:raise ControlError("Consulta ADB local expirou.")
        sock.settimeout(remaining)
        chunk=sock.recv(count-len(data))
        if not chunk:raise ControlError("Resposta incompleta do ADB local.")
        data.extend(chunk)
    return bytes(data)

def adb_host_query(kind):
    """Only two fixed read-only ADB host services on an already-running loopback daemon.
    Never execute the adb CLI query that could start/restart the server.
    https://android.googlesource.com/platform/packages/modules/adb/+/HEAD/docs/dev/services.md
    """
    if kind=="version":request=b"host:version"
    elif kind=="devices":request=b"host:devices-l"
    else:raise ControlError("Consulta ADB não autorizada.")
    try:
        with socket.create_connection(("127.0.0.1",5037),timeout=1.5) as sock:
            deadline=time.monotonic()+2.0
            sock.settimeout(1.5)
            sock.sendall(f"{len(request):04x}".encode("ascii")+request)
            if _recv_exact(sock,4,deadline)!=b"OKAY":raise ControlError("Servidor ADB local recusou a consulta.")
            raw_length=_recv_exact(sock,4,deadline)
            if not re.fullmatch(rb"[0-9a-fA-F]{4}",raw_length):raise ControlError("Resposta ADB inválida.")
            length=int(raw_length,16)
            if (kind=="version" and length!=4) or length>65535:raise ControlError("Resposta ADB inválida.")
            return _recv_exact(sock,length,deadline)
    except ControlError:raise
    except OSError:raise ControlError("Servidor ADB local não está ativo ou não respondeu. Abra o pareamento manualmente; o Dot Connect não iniciará o servidor.") from None

class LocalControl:
    """Explicit local launcher; no operation in __init__. One owned process and no reconnect."""
    def __init__(self,home=None,*,run=None,popen=None,verify=None,platform=None,host_query=None):
        self._home=Path(home) if home is not None else Path.home()
        self._run=run or subprocess.run;self._popen=popen or subprocess.Popen
        self._verify=verify or verify_install;self._platform=platform or sys.platform;self._host_query=host_query or adb_host_query
        self._lock=threading.RLock();self._cancel=threading.Event()
        self._starting=False;self._process=None

    def _engine(self):
        if self._platform!="win32":raise ControlError("Controle local disponível apenas no PC Windows autorizado.")
        return self._verify(self._home)

    def _command(self,args,engine):
        try:
            result=self._run(args,cwd=str(engine),env=local_env(engine),shell=False,stdin=subprocess.DEVNULL,
                capture_output=True,text=True,encoding="utf-8",errors="replace",timeout=8,
                creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
        except (OSError,subprocess.TimeoutExpired,ValueError):raise ControlError("A operação local não respondeu. Nenhum pareamento foi iniciado.") from None
        if result.returncode!=0 or not isinstance(result.stdout,str) or len(result.stdout)>200000:
            raise ControlError("Operação local indisponível. Nenhum pareamento foi iniciado.")
        return result.stdout

    def _check_version(self,engine):
        out=self._command([str(engine/"scrcpy.exe"),"--version"],engine)
        if not re.search(r"(?m)^scrcpy\s+5\.2(?:\s|$)",out):raise ControlError("Versão scrcpy incompatível.")
        helptext=self._command([str(engine/"scrcpy.exe"),"--help"],engine)
        for option in ("--serial","--window-title","--video-codec","--max-size","--max-fps","--video-bit-rate","--no-audio","--no-clipboard-autosync","--keyboard","--mouse","--gamepad","--no-power-on"):
            if option not in helptext:raise ControlError("O motor não oferece os controles locais esperados.")
        adb=self._command([str(engine/"adb.exe"),"version"],engine)
        match=re.search(r"(?m)^Android Debug Bridge version 1\.0\.([0-9]{1,5})(?:\s|$)",adb)
        if not match:raise ControlError("ADB oficial indisponível.")
        return int(match.group(1))

    def _list(self,expected_version):
        server=self._host_query("version")
        if not isinstance(server,bytes) or not re.fullmatch(rb"[0-9a-fA-F]{4}",server) or int(server,16)!=expected_version:
            raise ControlError("Servidor ADB local incompatível. Nenhum reinício será feito.")
        raw=self._host_query("devices")
        try:body=raw.decode("utf-8","strict")
        except (UnicodeError,AttributeError):raise ControlError("Resposta ADB inválida.") from None
        return parse_devices("List of devices attached\n"+body)

    def discover(self):
        if self.active():raise ControlError("Encerre a sessão de controle local antes de listar.")
        if self._cancel.is_set():raise ControlError("Controle local cancelado.")
        engine=self._engine();expected_version=self._check_version(engine)
        if self._cancel.is_set():raise ControlError("Controle local cancelado.")
        return self._list(expected_version)

    def _assert_no_other_scrcpy(self,engine):
        # Read-only local process inventory for one executable name; never stop any unrelated process.
        tasklist=Path(os.environ.get("SystemRoot",r"C:\Windows"))/"System32"/"tasklist.exe"
        out=self._command([str(tasklist),"/FI","IMAGENAME eq scrcpy.exe","/FO","CSV","/NH"],engine)
        for row in csv.reader(out.splitlines()):
            if row and row[0].strip().lower()=="scrcpy.exe":raise ControlError("Já há uma janela scrcpy aberta. Encerre-a manualmente antes de iniciar outra.")

    def active(self):
        with self._lock:return self._starting or (self._process is not None and self._process.poll() is None)

    def start(self,device,size,fps,confirmed,keyboard=False):
        if confirmed is not True or not recognized(device):raise ControlError("Selecione e confirme uma conexão local autorizada.")
        if type(size) is not int or size not in QUALITY or type(fps) is not int or fps not in FPS or type(keyboard) is not bool:raise ControlError("Qualidade, taxa de quadros ou entrada inválida.")
        with self._lock:
            if self.active():raise ControlError("Já existe uma operação de controle local.")
            if self._cancel.is_set():raise ControlError("Controle local cancelado. Inicie uma nova seleção explícita.")
            self._starting=True;self._process=None
        try:
            engine=self._engine();expected_version=self._check_version(engine)
            if self._cancel.is_set():raise ControlError("Controle local cancelado.")
            if device not in self._list(expected_version):raise ControlError("Dispositivo não está autorizado no mesmo endereço. Atualize a lista no PC; não será reconectado automaticamente.")
            if self._cancel.is_set():raise ControlError("Controle local cancelado.")
            self._assert_no_other_scrcpy(engine)
            engine=self._engine()  # verify original ZIP and installed runtime again at launch boundary
            if device not in self._list(expected_version):raise ControlError("O dispositivo já não está autorizado no mesmo endereço.")
            args=control_args(engine,device,size,fps,confirmed,keyboard)
            with self._lock:
                if self._cancel.is_set():raise ControlError("Controle local cancelado.")
                try:self._process=self._popen(args,cwd=str(engine),env=local_env(engine),shell=False,stdin=subprocess.DEVNULL,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,close_fds=True)
                except (OSError,ValueError):raise ControlError("Não foi possível abrir a janela de controle local.") from None
        finally:
            with self._lock:self._starting=False

    def poll(self):
        with self._lock:
            if self._process is None:return None
            rc=self._process.poll()
            if rc is not None:self._process=None
            return rc

    def stop(self):
        self._cancel.set()
        with self._lock:
            p=self._process
            if p is None:return True # pending start is canceled before launch
            try:
                if p.poll() is None:
                    p.terminate()
                    try:p.wait(timeout=2)
                    except subprocess.TimeoutExpired:
                        p.kill();p.wait(timeout=2)
                if p.poll() is None:return False
            except (OSError,subprocess.TimeoutExpired):return False
            finally:
                if p.poll() is not None:self._process=None
            return True
