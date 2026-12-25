"""Attended synthetic demo only. No video, arbitrary input, CLI commands or external relay."""
import hashlib
import hmac
import queue
import secrets
import socket
import ssl
import struct
import subprocess
import tempfile
import threading
import time
import shutil
from pathlib import Path
from network_discovery import private_ip

PORT=43872
LIMIT=120
MAGIC=b"DCM1"

def receive_exact(sock,count,deadline=None,clock=time.monotonic):
    data=bytearray()
    while len(data)<count:
        if deadline is not None:
            remaining=deadline-clock()
            if remaining<=0:raise TimeoutError("Deadline expired")
            sock.settimeout(min(4,remaining))
        chunk=sock.recv(count-len(data))
        if not chunk: raise OSError("Disconnected")
        data.extend(chunk)
    if deadline is not None and clock()>=deadline:raise TimeoutError("Deadline expired")
    return bytes(data)

def authorize_peer(presented,token,deadline,now):
    return len(token)==32 and now<deadline and hmac.compare_digest(presented,MAGIC+token)

def request_frame(sequence, operation):
    if not 1<=sequence<2147483647 or operation not in (0,1,2,3):
        raise ValueError("Unknown demo command")
    return struct.pack(">IB",sequence,operation)

class ManualDemo:
    def __init__(self,ip):
        if not private_ip(ip):raise ValueError("Use IPv4 privado do próprio PC.")
        self.ip=ip
        self.token=secrets.token_bytes(32)
        self.pin=""
        self.status="Preparando…"
        self.connected=False
        self.stop_event=threading.Event()
        self.pending=queue.Queue(maxsize=1)
        self.lock=threading.Lock()
        self.sockets=[]
        self.thread=threading.Thread(target=self.run,daemon=True)
    def start(self):self.thread.start()
    def attach(self,sock):
        with self.lock:
            if self.stop_event.is_set():
                sock.close()
                raise OSError("Stopped")
            self.sockets.append(sock)
    def stop(self):
        self.stop_event.set()
        self.connected=False
        self.token=b""
        with self.lock:
            for sock in self.sockets:
                try:sock.shutdown(socket.SHUT_RDWR)
                except OSError:pass
                try:sock.close()
                except OSError:pass
            self.sockets.clear()
        try:
            while True:self.pending.get_nowait()
        except queue.Empty:pass
    def click(self,operation):
        if operation not in (1,2,3) or not self.connected or self.stop_event.is_set():return False
        try:self.pending.put_nowait(operation);return True
        except queue.Full:return False
    def run(self):
        try:
            exe=shutil.which("openssl")
            if not exe:
                # Known Git for Windows installation; no downloads or remote helper.
                import os
                for env in ("ProgramFiles","ProgramFiles(x86)"):
                    candidate=Path(os.environ.get(env,"/nonexistent"))/"Git"/"usr"/"bin"/"openssl.exe"
                    if candidate.is_file():exe=str(candidate);break
            if not exe:raise OSError("OpenSSL ausente")
            with tempfile.TemporaryDirectory(prefix="dot-manual-demo-") as work:
                cert=Path(work)/"cert.pem";key=Path(work)/"key.pem"
                subprocess.run([exe,"req","-x509","-newkey","rsa:2048","-nodes","-days","1","-subj","/CN=DotConnectManualDemo","-keyout",str(key),"-out",str(cert)],
                    check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=15)
                context=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
                context.minimum_version=ssl.TLSVersion.TLSv1_2
                context.load_cert_chain(cert,key)
                listener=socket.socket(socket.AF_INET,socket.SOCK_STREAM)
                self.attach(listener);listener.bind((self.ip,PORT));listener.listen(1);listener.settimeout(0.5)
                self.pin=hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest()
                self.status="Aguardando autorização no telefone (2 min)."
                end=time.monotonic()+LIMIT
                raw=None
                while not self.stop_event.is_set() and time.monotonic()<end:
                    try:raw,_=listener.accept();break
                    except socket.timeout:pass
                if raw is None:return
                self.attach(raw);listener.close();raw.settimeout(4)
                peer=context.wrap_socket(raw,server_side=True,do_handshake_on_connect=False)
                self.attach(peer)
                remaining=end-time.monotonic()
                if remaining<=0:return
                peer.settimeout(min(4,remaining));peer.do_handshake()
                presented=receive_exact(peer,36,end)
                if not authorize_peer(presented,self.token,end,time.monotonic()):return
                self.token=b""
                remaining=end-time.monotonic()
                if remaining<=0:return
                peer.settimeout(min(4,remaining));peer.sendall(b"\x01")
                if time.monotonic()>=end:return
                if self.stop_event.is_set():return
                self.connected=True;self.status="Sessão manual fictícia ativa."
                sequence=1;end=time.monotonic()+LIMIT
                last=0.0
                while not self.stop_event.is_set() and time.monotonic()<end:
                    try:op=self.pending.get(timeout=0.6)
                    except queue.Empty:op=0
                    if self.stop_event.wait(max(0,0.15-(time.monotonic()-last))):break
                    if self.stop_event.is_set() or time.monotonic()>=end:break
                    operation_deadline=min(end,time.monotonic()+4)
                    remaining=operation_deadline-time.monotonic()
                    if remaining<=0:break
                    peer.settimeout(remaining);peer.sendall(request_frame(sequence,op))
                    if receive_exact(peer,5,operation_deadline)!=request_frame(sequence,1):return
                    last=time.monotonic();sequence+=1
        except (OSError,ValueError,subprocess.SubprocessError):
            pass
        finally:
            self.stop();self.pin="";self.status="Sessão encerrada. Inicie novo pareamento."

def main():
    import tkinter as tk
    root=tk.Tk();root.title("Dot Connect — demonstração manual 0.4.5")
    tk.Label(root,text="Modo independente: somente três controles fictícios do aplicativo. Não é controle geral.",wraplength=480).pack(padx=10,pady=8)
    ip=tk.Entry(root,width=27);ip.pack()
    tk.Label(root,text="Informe o IPv4 privado deste PC.").pack()
    pairing=tk.Text(root,height=5,width=76,wrap="word");pairing.pack(padx=8,pady=5)
    status=tk.StringVar(value="Sem sessão.");tk.Label(root,textvariable=status).pack()
    active=None
    def launch():
        nonlocal active
        if active and active.thread.is_alive():return
        try:active=ManualDemo(ip.get().strip());active.start()
        except ValueError:status.set("IPv4 inválido.")
    def end():
        if active:active.stop()
    tk.Button(root,text="Criar sessão de demonstração",command=launch).pack()
    controls=[tk.Button(root,text=label,command=lambda op=op: active and active.click(op),state="disabled") for label,op in (("Somar",1),("Subtrair",2),("Alternar",3))]
    for b in controls:b.pack()
    tk.Button(root,text="Encerrar",command=end).pack(pady=5)
    def refresh():
        if active:
            status.set(active.status)
            text=(f"IPv4: {active.ip}\nPIN: {active.pin}\nToken: {active.token.hex()}" if active.pin and active.token else "")
            if pairing.get("1.0","end-1c")!=text:
                pairing.delete("1.0","end");pairing.insert("1.0",text)
            for b in controls:b.configure(state="normal" if active.connected and not active.stop_event.is_set() else "disabled")
        root.after(150,refresh)
    def close():end();root.destroy()
    root.protocol("WM_DELETE_WINDOW",close);refresh();root.mainloop()
if __name__=="__main__":main()
