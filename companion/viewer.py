"""Private LAN, attended, view-only Dot Connect desktop companion."""
import base64
import hashlib
import hmac
import ipaddress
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

PORT = 43871
MAX_FRAME = 1024 * 1024
MAX_SESSION = 15 * 60
NETWORKS = tuple(ipaddress.ip_network(x) for x in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"))

def private_ip(value):
    try:
        ip = ipaddress.IPv4Address(value)
        return any(ip in network for network in NETWORKS)
    except ValueError:
        return False

def receive_exact(sock, count, deadline):
    chunks = bytearray()
    while len(chunks) < count:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise TimeoutError("timeout")
        sock.settimeout(min(5, remaining))
        data = sock.recv(count - len(chunks))
        if not data:
            raise EOFError("disconnected")
        chunks.extend(data)
    return bytes(chunks)

def valid_frame(data):
    if len(data) < 33 or data[:8] != b"\x89PNG\r\n\x1a\n" or data[8:16] != b"\x00\x00\x00\rIHDR":
        return False
    w, h = struct.unpack(">II", data[16:24])
    return 1 <= w <= 720 and 1 <= h <= 720

def pair(sock, token, deadline):
    supplied = receive_exact(sock, 64, deadline)
    if not hmac.compare_digest(supplied, token.encode("ascii")):
        raise PermissionError("wrong one-time token")
    sock.sendall(b"\x01")

def receive_frame(sock, deadline):
    size = struct.unpack(">I", receive_exact(sock, 4, deadline))[0]
    if not 1 <= size <= MAX_FRAME:
        raise ValueError("invalid frame size")
    data = receive_exact(sock, size, deadline)
    if not valid_frame(data):
        raise ValueError("invalid PNG")
    return data

class Session:
    def __init__(self, ip):
        if not private_ip(ip):
            raise ValueError("Use um IPv4 privado do próprio PC.")
        self.ip = ip
        self.token = secrets.token_hex(32)
        self.fingerprint = None
        self.stop_event = threading.Event()
        self.frames = queue.Queue(maxsize=1)
        self.events = queue.Queue()
        self.listener = None
        self.client = None
        self.lock = threading.Lock()
        self.thread = threading.Thread(target=self.run, daemon=True)

    def start(self):
        self.thread.start()

    def stop(self):
        self.stop_event.set()
        with self.lock:
            for sock in (self.client, self.listener):
                if sock is not None:
                    try:
                        sock.shutdown(socket.SHUT_RDWR)
                    except OSError:
                        pass
                    sock.close()
        self.clear()

    def clear(self):
        while True:
            try: self.frames.get_nowait()
            except queue.Empty: return

    def run(self):
        try:
            with tempfile.TemporaryDirectory(prefix="dot-connect-tls-") as temp:
                cert, key = Path(temp)/"cert.pem", Path(temp)/"key.pem"
                subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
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
                    listener.settimeout(120)
                    self.events.put(("pair", None))
                    raw, peer = listener.accept()
                    with raw:
                        with self.lock:
                            if self.stop_event.is_set(): return
                            self.client = raw
                        listener.close()  # one attempt only; no reconnection
                        if not private_ip(peer[0]):
                            raise PermissionError("private peers only")
                        raw.settimeout(5)
                        with ctx.wrap_socket(raw, server_side=True, do_handshake_on_connect=False) as tls:
                            with self.lock:
                                if self.stop_event.is_set(): return
                                self.client = tls
                            tls.do_handshake()
                            deadline = time.monotonic() + MAX_SESSION
                            pair(tls, self.token, min(deadline, time.monotonic()+5))
                            self.token = ""
                            self.events.put(("connected", None))
                            while not self.stop_event.is_set():
                                data = receive_frame(tls, min(deadline, time.monotonic()+5))
                                if self.stop_event.is_set(): break
                                self.clear()
                                try: self.frames.put_nowait(data)
                                except queue.Full: pass
                                tls.sendall(b"\x01")
        except Exception as error:
            # Do not display secrets, frame contents, network payloads or exception traces.
            if not self.stop_event.is_set():
                self.events.put(("error", type(error).__name__))
        finally:
            self.stop()
            self.token = ""
            self.events.put(("ended", None))

class Viewer:
    def __init__(self, root):
        self.root = root
        self.root.title("Dot Connect — visualizador privado")
        self.root.configure(bg="#121212")
        self.session = None
        self.photo = None
        self.ip = tk.Entry(root, width=30)
        self.ip.pack(padx=12,pady=8)
        self.status = tk.Label(root, text="Informe o IPv4 privado deste PC.", bg="#121212", fg="#e6e6e6")
        self.status.pack()
        self.pair_info = tk.Text(root, height=5, width=76, bg="#202020", fg="#ffffff")
        self.pair_info.pack(padx=12,pady=8)
        self.pair_info.config(state="disabled")
        self.start_button = tk.Button(root, text="Aguardar pareamento (2 min)", command=self.start)
        self.start_button.pack()
        tk.Button(root,text="Encerrar",command=self.stop).pack()
        self.image = tk.Label(root,bg="#121212")
        self.image.pack(padx=12,pady=8)
        self.root.protocol("WM_DELETE_WINDOW",self.close)
        self.root.after(100,self.refresh)

    def text(self,value):
        self.pair_info.config(state="normal")
        self.pair_info.delete("1.0","end")
        self.pair_info.insert("1.0",value)
        self.pair_info.config(state="disabled")

    def start(self):
        if self.session is not None: return
        try: self.session=Session(self.ip.get().strip())
        except ValueError:
            self.status.config(text="IPv4 privado inválido.")
            return
        self.start_button.config(state="disabled")
        self.status.config(text="Preparando certificado temporário…")
        self.session.start()

    def clear(self):
        self.text("")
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
        s=self.session
        if s:
            while True:
                try: event, detail = s.events.get_nowait()
                except queue.Empty: break
                if event=="pair" and not s.stop_event.is_set():
                    self.status.config(text="Insira os dados no telefone de confiança. Não encaminhe.")
                    self.text(f"IP: {s.ip}\nCertificado: {s.fingerprint}\nCódigo único: {s.token}")
                elif event=="connected" and not s.stop_event.is_set():
                    self.text("")
                    self.status.config(text="● Visualização ativa • sem gravação")
                elif event=="error":
                    self.status.config(text="Falha de conexão: "+detail)
                elif event=="ended":
                    self.clear()
                    self.status.config(text="Sessão encerrada. Gere outro pareamento para reconectar.")
                    self.session=None
                    self.start_button.config(state="normal")
            if self.session is s and not s.stop_event.is_set():
                try:
                    data=s.frames.get_nowait()
                    self.photo=tk.PhotoImage(data=base64.b64encode(data),format="png")
                    self.image.config(image=self.photo)
                except queue.Empty: pass
                except tk.TclError:
                    self.stop()
        self.root.after(100,self.refresh)

if __name__ == "__main__":
    import tkinter as tk
    window=tk.Tk()
    Viewer(window)
    window.mainloop()
