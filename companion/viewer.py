"""Private LAN, attended, view-only Dot Connect desktop companion."""
import base64
import os
import shutil
import sys
import re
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
from pathlib import Path

from h264_decoder import Decoder, pair, receive_record, _load_av

PORT = 43871
MAX_FRAME = 1024 * 1024
MAX_SESSION = 15 * 60
PAIR_WINDOW = 5 * 60
QR_WHEEL="qrcode-8.2-py3-none-any.whl"
QR_SHA256="16e64e0716c14960108e85d853062c9e8bba5ca8252c0b4d0231b9df4060ff4f"
from network_discovery import (private_ip,normalize_networks,default_network,detect_networks,
    route_only_ipv4,update_selection,choice_label)

def openssl_executable():
    found=shutil.which("openssl")
    if found:return found
    if os.name=="nt":
        for var in ("ProgramFiles","ProgramFiles(x86)"):
            root=os.environ.get(var)
            if root:
                candidate=Path(root)/"Git"/"usr"/"bin"/"openssl.exe"
                if candidate.is_file():return str(candidate)
    raise FileNotFoundError("OpenSSL não encontrado")

def pairing_payload(ip,pin,token):
    if not private_ip(ip) or not re.fullmatch(r"[0-9a-f]{64}",pin or "") or not re.fullmatch(r"[0-9a-f]{64}",token or ""):
        raise ValueError("pareamento inválido")
    return f"dotconnect:2:{ip}:{pin}:{token}"

def qr_matrix(payload):
    base=Path(__file__).resolve().parent
    wheel=next((x for x in (base/"vendor"/QR_WHEEL,base.parent/"deps"/QR_WHEEL) if x.is_file()),None)
    if wheel is None or hashlib.sha256(wheel.read_bytes()).hexdigest()!=QR_SHA256:
        raise RuntimeError("Biblioteca QR ausente ou inválida")
    if str(wheel) not in sys.path:sys.path.insert(0,str(wheel))
    import qrcode
    if not str(qrcode.__file__).startswith(str(wheel)+os.sep):
        # zipimport may use forward slashes on Windows.
        if not str(qrcode.__file__).replace("\\","/").startswith(str(wheel).replace("\\","/")+"/"):
            raise RuntimeError("Origem QR inválida")
    q=qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_M,border=4)
    q.add_data(payload);q.make(fit=True)
    return q.get_matrix()

class Session:
    def __init__(self, ip):
        if not private_ip(ip):
            raise ValueError("Use um IPv4 privado do próprio PC.")
        self.ip = ip
        self.token = secrets.token_hex(32)
        self.fingerprint = None
        self.pair_deadline = 0.0
        self.stop_event = threading.Event()
        self.frames = queue.Queue(maxsize=1)
        self.events = queue.Queue()
        self.listener = None
        self.client = None
        self.raw_client = None
        self.lock = threading.Lock()
        self.thread = threading.Thread(target=self.run, daemon=True)

    def start(self):
        self.thread.start()

    def stop(self):
        self.stop_event.set()
        self.token = ""
        with self.lock:
            for sock in (self.raw_client, self.client, self.listener):
                if sock is not None:
                    try:
                        sock.shutdown(socket.SHUT_RDWR)
                    except OSError:
                        pass
                    try:sock.close()
                    except OSError:pass
            self.clear()

    def clear(self):
        while True:
            try: self.frames.get_nowait()
            except queue.Empty: return

    def publish(self,data):
        with self.lock:
            if self.stop_event.is_set():return False
            self.clear()
            try:self.frames.put_nowait(data)
            except queue.Full:return False
            return True

    def run(self):
        decoder = None
        try:
            # Verify/import decoder before advertising a pairing session.
            decoder = Decoder(_load_av())
            if self.stop_event.is_set():return
            with tempfile.TemporaryDirectory(prefix="dot-connect-tls-") as temp:
                cert, key = Path(temp)/"cert.pem", Path(temp)/"key.pem"
                subprocess.run([openssl_executable(), "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                    "-keyout", str(key), "-out", str(cert), "-days", "1",
                    "-subj", "/CN=Dot Connect attended viewer"], check=True,
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=20)
                der = ssl.PEM_cert_to_DER_cert(cert.read_text())
                self.fingerprint = hashlib.sha256(der).hexdigest()
                ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
                ctx.minimum_version = ssl.TLSVersion.TLSv1_2
                ctx.load_cert_chain(cert, key)
                with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as listener:
                    with self.lock:
                        if self.stop_event.is_set(): return
                        self.listener = listener
                    listener.bind((self.ip, PORT))
                    listener.listen(1)
                    listener.settimeout(PAIR_WINDOW)
                    self.pair_deadline=time.monotonic()+PAIR_WINDOW
                    self.events.put(("pair", None))
                    raw, peer = listener.accept()
                    with raw:
                        with self.lock:
                            if self.stop_event.is_set(): return
                            self.client = raw
                            self.raw_client = raw
                        listener.close()  # one attempt only; no reconnection
                        if not private_ip(peer[0]):
                            raise PermissionError("private peers only")
                        raw.settimeout(5)
                        with ctx.wrap_socket(raw, server_side=True, do_handshake_on_connect=False) as tls:
                            with self.lock:
                                if self.stop_event.is_set(): return
                                self.client = tls
                            tls.do_handshake()
                            pair(tls, self.token, min(self.pair_deadline, time.monotonic()+5))
                            deadline = time.monotonic() + MAX_SESSION
                            self.token = ""
                            self.events.put(("connected", None))
                            while not self.stop_event.is_set():
                                kind,pts,payload=receive_record(tls,min(deadline,time.monotonic()+5))
                                if self.stop_event.is_set():break
                                data=decoder.process(kind,pts,payload)
                                # Synchronous decoder/ACK backpressure; display is latest frame only.
                                if self.stop_event.is_set() or time.monotonic()>=deadline:break
                                if data is not None and not self.publish(data):break
                                if self.stop_event.is_set():break
                                tls.settimeout(max(0.001,min(5,deadline-time.monotonic())))
                                tls.sendall(b"\x01")
        except Exception as error:
            # Do not display secrets, frame contents, network payloads or exception traces.
            if not self.stop_event.is_set():
                self.events.put(("error", type(error).__name__))
        finally:
            if decoder is not None:decoder.clear()
            self.stop()
            self.token = ""
            self.events.put(("ended", None))

class Viewer:
    def __init__(self, root):
        self.root = root
        self.root.title("Dot Connect — visualizador H.264 0.4")
        self.root.configure(bg="#121212")
        self.session = None
        self.photo = None
        self.networks=[]
        self.choices={}
        self.discovery_queue=queue.Queue()
        self.discovering=False
        self.auto_value=""
        self.pending_network=None
        self.ip=ttk.Combobox(root,values=[],width=46)
        self.ip.pack(padx=12,pady=8)
        self.network_button=tk.Button(root,text="Atualizar rede",command=self.refresh_networks)
        self.network_button.pack(pady=2)
        self.status=tk.Label(root,text="Detectando rede local…",bg="#121212",fg="#e6e6e6")
        self.status.pack()
        self.qr_canvas=tk.Canvas(root,width=450,height=450,bg="#121212",highlightthickness=0)
        self.manual_button=tk.Button(root,text="Mostrar dados manuais",command=self.toggle_manual,state="disabled")
        self.manual_button.pack(pady=5)
        self.pair_info=tk.Text(root,height=5,width=76,bg="#202020",fg="#ffffff",state="disabled")
        self.start_button=tk.Button(root,text="Gerar QR (5 min)",command=self.start)
        self.start_button.pack()
        tk.Button(root,text="Encerrar",command=self.stop).pack()
        self.image=tk.Label(root,bg="#121212")
        self.image.pack(padx=12,pady=8)
        self.manual_visible=False
        self.qr_ready=False
        self.last_error=None
        self.root.protocol("WM_DELETE_WINDOW",self.close)
        self.root.after(30,self.refresh)
        self.refresh_networks()

    def refresh_networks(self):
        if self.discovering or self.session is not None:return
        self.discovering=True
        self.network_button.config(state="disabled")
        self.status.config(text="Detectando rede local…")
        def discover():
            route=None;rows=[]
            try:
                route=route_only_ipv4()
                self.discovery_queue.put(("route",[],route))
                rows=detect_networks()
            except (OSError,RuntimeError,ValueError,TypeError):pass
            finally:self.discovery_queue.put(("done",rows,route))
        try:threading.Thread(target=discover,daemon=True).start()
        except RuntimeError:
            self.discovering=False
            self.network_button.config(state="normal")
            self.status.config(text="Descoberta indisponível. Informe o IPv4 privado.")

    def apply_network_discovery(self,kind,rows,route):
        final=kind=="done"
        if self.session is not None:
            # Do not modify the selected address, dropdown, or status during a live session.
            self.pending_network=(kind,rows,route)
            if final:self.discovering=False
            return
        current=self.ip.get().strip()
        preserved_ip=self.choices.get(current)
        networks,selected,auto=update_selection(current,self.auto_value,rows,route,final)
        choices={choice_label(row):row[1] for row in networks}
        if selected==current and preserved_ip and current not in choices:
            choices[current]=preserved_ip
        self.networks=networks;self.choices=choices
        self.ip.config(values=list(choices))
        if self.session is None:
            self.ip.set(selected);self.auto_value=auto
            if not final:self.status.config(text="Rota local detectada; verificando Wi-Fi…" if route else "Detectando adaptadores…")
            elif selected and private_ip(choices.get(selected,selected)):self.status.config(text="Rede detectada. Confira e gere o QR." if rows else "Rota local detectada. Confira e gere o QR.")
            elif networks:self.status.config(text="Mais de uma rede; selecione a correta.")
            else:self.status.config(text="Sem rede privada detectada; informe o IPv4 do PC.")
        if final:
            self.discovering=False
            if self.session is None:self.network_button.config(state="normal")

    def text(self,value):
        self.pair_info.config(state="normal")
        self.pair_info.delete("1.0","end")
        self.pair_info.insert("1.0",value)
        self.pair_info.config(state="disabled")

    def start(self):
        if self.session is not None: return
        try: self.session=Session(self.choices.get(self.ip.get().strip(),self.ip.get().strip()))
        except ValueError:
            self.status.config(text="IPv4 privado inválido.")
            return
        self.start_button.config(state="disabled")
        self.network_button.config(state="disabled")
        self.last_error=None;self.qr_ready=False
        self.status.config(text="Preparando certificado temporário…")
        self.session.start()

    def render_qr(self,s):
        matrix=qr_matrix(pairing_payload(s.ip,s.fingerprint,s.token))
        self.qr_canvas.delete("all")
        scale=max(1,440//len(matrix));size=scale*len(matrix);offset=(450-size)//2
        self.qr_canvas.create_rectangle(offset,offset,offset+size,offset+size,fill="white",outline="")
        for y,row in enumerate(matrix):
            for x,on in enumerate(row):
                if on:self.qr_canvas.create_rectangle(offset+x*scale,offset+y*scale,offset+(x+1)*scale,offset+(y+1)*scale,fill="black",outline="")
        self.qr_canvas.pack(padx=8,pady=8)
        self.qr_ready=True

    def toggle_manual(self):
        s=self.session
        if not s or s.stop_event.is_set() or not s.token or not s.fingerprint:return
        if self.manual_visible:
            self.pair_info.pack_forget();self.text("");self.manual_visible=False
            self.manual_button.config(text="Mostrar dados manuais")
        else:
            self.text(f"IP: {s.ip}\nCertificado: {s.fingerprint}\nCódigo único: {s.token}")
            self.pair_info.pack(padx=12,pady=8);self.manual_visible=True
            self.manual_button.config(text="Ocultar dados manuais")

    def clear_pairing(self):
        self.text("");self.pair_info.pack_forget();self.qr_canvas.delete("all");self.qr_canvas.pack_forget()
        self.manual_visible=False;self.qr_ready=False;self.manual_button.config(state="disabled",text="Mostrar dados manuais")

    def clear(self):
        self.clear_pairing()
        self.image.config(image="")
        self.photo=None

    def stop(self):
        if self.session:
            self.session.stop()
            self.status.config(text="Encerrando…")
        self.clear()

    def close(self):
        self.stop()
        self.root.destroy()

    def refresh(self):
        while True:
            try: kind,rows,route=self.discovery_queue.get_nowait()
            except queue.Empty: break
            self.apply_network_discovery(kind,rows,route)
        s=self.session
        if s:
            while True:
                try: event, detail = s.events.get_nowait()
                except queue.Empty: break
                if event=="pair" and not s.stop_event.is_set():
                    self.manual_button.config(state="normal")
                    try:self.render_qr(s)
                    except (ValueError,RuntimeError,ImportError,tk.TclError):
                        self.status.config(text="QR indisponível; use dados manuais.")
                        # Manual disclosure requires the owner to press the button.
                elif event=="connected" and not s.stop_event.is_set():
                    self.clear_pairing()
                    self.status.config(text="● Conectado • aguardando vídeo")
                elif event=="error":
                    self.last_error=detail;self.status.config(text="Falha de conexão: "+detail)
                elif event=="ended":
                    self.clear()
                    terminal_text="Falha: "+self.last_error+". Gere outro QR." if self.last_error else "Sessão encerrada. Gere outro QR."
                    self.status.config(text=terminal_text)
                    self.session=None
                    self.start_button.config(state="normal")
                    self.network_button.config(state="disabled" if self.discovering else "normal")
                    if self.pending_network is not None:
                        pending=self.pending_network;self.pending_network=None
                        # Apply discovery only to the next session, not to the session that ended.
                        self.apply_network_discovery(*pending)
                        self.status.config(text=terminal_text)
            if self.session is s and s.stop_event.is_set():self.clear()
            if self.session is s and not s.stop_event.is_set():
                if s.token and s.pair_deadline:
                    remaining=max(0,int(s.pair_deadline-time.monotonic()))
                    self.status.config(text=f"{'Escaneie no telefone' if self.qr_ready else 'QR indisponível; dados manuais'} • {remaining//60:02d}:{remaining%60:02d}")
                    if remaining<=0:self.stop()
                elif not s.token and (self.manual_visible or self.qr_ready):self.clear_pairing()
                try:
                    data=s.frames.get_nowait()
                    photo=tk.PhotoImage(data=data,format="PPM")
                    if s.stop_event.is_set():self.clear()
                    else:
                        self.photo=photo
                        self.image.config(image=self.photo)
                        self.status.config(text="● Vídeo ativo • sem gravação")
                except queue.Empty: pass
                except tk.TclError:
                    self.stop()
        self.root.after(30,self.refresh)

if __name__ == "__main__":
    import tkinter as tk
    from tkinter import ttk
    window=tk.Tk()
    style=ttk.Style(window)
    style.theme_use("clam")
    style.configure("TCombobox",fieldbackground="#202020",background="#282828",foreground="#e6e6e6")
    window.option_add("*TCombobox*Listbox.background","#202020")
    window.option_add("*TCombobox*Listbox.foreground","#e6e6e6")
    Viewer(window)
    window.mainloop()
