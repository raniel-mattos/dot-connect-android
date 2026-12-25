"""Owner-initiated local scrcpy session. No phone shell, pairing, reconnect or relay API."""
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
import csv
import hashlib
import ipaddress
import os
import re
import stat
import subprocess
import sys
import threading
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
    env["SCRCPY_SERVER_PATH"]=str(engine/"scrcpy-server")
    return env

def control_args(engine,device,size,fps,confirmed):
    if confirmed is not True or not recognized(device):raise ControlError("Selecione e autorize o dispositivo local explicitamente.")
    if type(size) is not int or size not in QUALITY or type(fps) is not int or fps not in FPS:
        raise ControlError("Qualidade ou taxa de quadros inválida.")
    # Only pointer control, no arbitrary arguments or programmatic input. Official scrcpy UI retains its own shortcuts.
    return [str(engine/"scrcpy.exe"),"--serial="+device.serial,"--window-title="+WINDOW_TITLE,
            "--video-codec=h264","--max-size="+str(size),"--max-fps="+str(fps),"--video-bit-rate="+QUALITY[size],
            "--no-audio","--no-clipboard-autosync","--keyboard=disabled","--mouse=sdk","--gamepad=disabled","--no-power-on"]

class LocalControl:
    """Explicit local launcher; no operation in __init__. One owned process and no reconnect."""
    def __init__(self,home=None,*,run=None,popen=None,verify=None,platform=None):
        self._home=Path(home) if home is not None else Path.home()
        self._run=run or subprocess.run;self._popen=popen or subprocess.Popen
        self._verify=verify or verify_install;self._platform=platform or sys.platform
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
        if "Android Debug Bridge version" not in adb:raise ControlError("ADB oficial indisponível.")

    def _list(self,engine):
        return parse_devices(self._command([str(engine/"adb.exe"),"-H","127.0.0.1","-P","5037","devices","-l"],engine))

    def discover(self):
        if self.active():raise ControlError("Encerre a sessão de controle local antes de listar.")
        if self._cancel.is_set():raise ControlError("Controle local cancelado.")
        engine=self._engine();self._check_version(engine)
        if self._cancel.is_set():raise ControlError("Controle local cancelado.")
        return self._list(engine)

    def _assert_no_other_scrcpy(self,engine):
        # Read-only local process inventory for one executable name; never stop any unrelated process.
        tasklist=Path(os.environ.get("SystemRoot",r"C:\Windows"))/"System32"/"tasklist.exe"
        out=self._command([str(tasklist),"/FI","IMAGENAME eq scrcpy.exe","/FO","CSV","/NH"],engine)
        for row in csv.reader(out.splitlines()):
            if row and row[0].strip().lower()=="scrcpy.exe":raise ControlError("Já há uma janela scrcpy aberta. Encerre-a manualmente antes de iniciar outra.")

    def active(self):
        with self._lock:return self._starting or (self._process is not None and self._process.poll() is None)

    def start(self,device,size,fps,confirmed):
        if confirmed is not True or not recognized(device):raise ControlError("Selecione e confirme uma conexão local autorizada.")
        if type(size) is not int or size not in QUALITY or type(fps) is not int or fps not in FPS:raise ControlError("Qualidade ou taxa de quadros inválida.")
        with self._lock:
            if self.active():raise ControlError("Já existe uma operação de controle local.")
            if self._cancel.is_set():raise ControlError("Controle local cancelado. Inicie uma nova seleção explícita.")
            self._starting=True;self._process=None
        try:
            engine=self._engine();self._check_version(engine)
            if self._cancel.is_set():raise ControlError("Controle local cancelado.")
            if device not in self._list(engine):raise ControlError("Dispositivo não está autorizado no mesmo endereço. Atualize a lista no PC; não será reconectado automaticamente.")
            if self._cancel.is_set():raise ControlError("Controle local cancelado.")
            self._assert_no_other_scrcpy(engine)
            engine=self._engine()  # verify original ZIP and installed runtime again at launch boundary
            args=control_args(engine,device,size,fps,confirmed)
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
