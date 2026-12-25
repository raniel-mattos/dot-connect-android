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

from h264_decoder import Decoder, pair, receive_record, _load_av, CONFIG, pts_limit
from display_fit import scale_ppm
from control_flow import LocalFlow
from command_bridge import Bridge, BridgeError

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

def pairing_payload(ip,pin,token,mode=0):
    pts_limit(mode)
    if not private_ip(ip) or not re.fullmatch(r"[0-9a-f]{64}",pin or "") or not re.fullmatch(r"[0-9a-f]{64}",token or ""):
        raise ValueError("pareamento inválido")
    return f"dotconnect:3:{mode}:{ip}:{pin}:{token}"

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
    def __init__(self, ip, mode=0):
        pts_limit(mode)
        self.mode = mode
        self.mode_label = "Sem limite" if mode==1 else "15 min"
        self.session_deadline = None
        if not private_ip(ip):
            raise ValueError("Use um IPv4 privado do próprio PC.")
        self.ip = ip
        self.token = secrets.token_hex(32)
        self.fingerprint = None
        self.pair_deadline = 0.0
        self.stop_event = threading.Event()
        self.frames = queue.Queue(maxsize=1)
        self.epoch = 0
        self.events = queue.Queue()
        self.listener = None
        self.client = None
        self.raw_client = None
        self.lock = threading.Lock()
        self.thread = threading.Thread(target=self.run, daemon=True)

    def start(self):
        self.thread.start()

    def operation_deadline(self):
        # Separate the explicitly selected duration from per-operation inactivity.
        limit=time.monotonic()+5
        return min(limit,self.session_deadline) if self.session_deadline is not None else limit

    def expired(self):
        return self.session_deadline is not None and time.monotonic()>=self.session_deadline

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

    def invalidate_frame(self):
        """Atomically discard prior dimensions; UI observes epoch without queued events."""
        with self.lock:
            if self.stop_event.is_set():return False
            self.epoch+=1
            self.clear()
            return True

    def publish(self,data):
        with self.lock:
            if self.stop_event.is_set():return False
            self.clear()
            try:self.frames.put_nowait((self.epoch,data))
            except queue.Full:return False
            return True

    def run(self):
        decoder = None
        try:
            # Verify/import decoder before advertising a pairing session.
            decoder = Decoder(_load_av(),mode=self.mode)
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
                            pair(tls, self.token, min(self.pair_deadline, time.monotonic()+5),self.mode)
                            self.session_deadline = time.monotonic() + MAX_SESSION if self.mode==0 else None
                            self.token = ""
                            self.events.put(("connected", None))
                            while not self.stop_event.is_set():
                                kind,pts,payload=receive_record(tls,self.operation_deadline(),self.mode)
                                if self.stop_event.is_set():break
                                changed = kind==CONFIG and decoder.config!=payload
                                data=decoder.process(kind,pts,payload)
                                if changed and not self.invalidate_frame():break
                                # Synchronous decoder/ACK backpressure; display is latest frame only.
                                if self.stop_event.is_set() or self.expired():break
                                if data is not None and not self.publish(data):break
                                if self.stop_event.is_set() or self.expired():break
                                tls.settimeout(max(0.001,self.operation_deadline()-time.monotonic()))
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
        self.root.title("Dot Connect — visualizador 0.5.1 • H.264 / Controle local")
        self.root.configure(bg="#121212")
        self.root.geometry("720x820")
        self.root.minsize(290, 240)
        self.session = None
        self.photo = None
        self.source_frame = None
        self.source_epoch = None
        self.resize_pending = False
        self.active_view = False
        self.fullscreen = False
        self.networks=[]
        self.choices={}
        self.discovery_queue=queue.Queue()
        self.discovering=False
        self.auto_value=""
        self.pending_network=None
        self.control=LocalFlow()
        self.closing=False
        self.bridge=Bridge()
        self.bridge_target=None
        # Permanent compact controls above the canvas, including during fullscreen.
        self.toolbar=tk.Frame(root,bg="#121212")
        self.toolbar.pack(side="top",fill="x")
        self.stop_button=tk.Button(self.toolbar,text="Encerrar",command=self.stop)
        self.stop_button.pack(side="right",padx=3,pady=2)
        self.full_button=tk.Button(self.toolbar,text="Tela cheia",command=self.toggle_fullscreen)
        self.full_button.pack(side="right",padx=3,pady=2)
        self.bridge_button=tk.Button(self.toolbar,text="Ponte local",command=self.toggle_bridge,state="disabled")
        self.bridge_button.pack(side="right",padx=3,pady=2)
        self.status=tk.Label(self.toolbar,text="Detectando rede local…",bg="#121212",fg="#e6e6e6",anchor="w")
        self.status.pack(side="left",fill="x",expand=True,padx=4)
        self.setup=tk.Frame(root,bg="#121212")
        self.setup.pack(fill="both",expand=True)
        self.ip=ttk.Combobox(self.setup,values=[],width=46)
        self.ip.pack(padx=12,pady=8)
        self.network_button=tk.Button(self.setup,text="Atualizar rede",command=self.refresh_networks)
        self.network_button.pack(pady=2)
        self.qr_canvas=tk.Canvas(self.setup,width=450,height=450,bg="#121212",highlightthickness=0)
        self.manual_button=tk.Button(self.setup,text="Mostrar dados manuais",command=self.toggle_manual,state="disabled")
        self.manual_button.pack(pady=5)
        self.pair_info=tk.Text(self.setup,height=5,width=76,bg="#202020",fg="#ffffff",state="disabled")
        self.unlimited=tk.BooleanVar(value=True)
        self.duration_check=tk.Checkbutton(self.setup,text="Sem limite de duração",variable=self.unlimited,command=self.update_duration_label,
            bg="#121212",fg="#e6e6e6",selectcolor="#202020",activebackground="#121212",activeforeground="#ffffff")
        self.duration_check.pack(pady=4)
        self.start_button=tk.Button(self.setup,text="Gerar QR · Sem limite",command=self.start)
        self.start_button.pack()
        self.control_button=tk.Button(self.setup,text="Controle local",command=self.open_control)
        self.control_button.pack(pady=8)
        self.control_panel=tk.Frame(root,bg="#121212")
        tk.Label(self.control_panel,text="Controle local — ADB já autorizado",bg="#121212",fg="#e6e6e6").pack(pady=8)
        tk.Label(self.control_panel,text="Escolha o aparelho explicitamente",bg="#121212",fg="#e6e6e6").pack()
        self.control_device=ttk.Combobox(self.control_panel,values=[],state="readonly",width=45)
        self.control_device.pack(pady=8)
        self.control_resolution=ttk.Combobox(self.control_panel,values=("720","960","1080"),state="readonly",width=10)
        self.control_resolution.set("960")
        self.control_resolution.pack(pady=4)
        self.control_fps=ttk.Combobox(self.control_panel,values=("15","20"),state="readonly",width=10)
        self.control_fps.set("20")
        self.control_fps.pack(pady=4)
        tk.Label(self.control_panel,text="Resolução máxima / quadros por segundo",bg="#121212",fg="#e6e6e6").pack()
        self.control_keyboard=tk.BooleanVar(value=False)
        self.control_keyboard_box=tk.Checkbutton(self.control_panel,text="Usar teclado do PC (opcional)",variable=self.control_keyboard,bg="#121212",fg="#e6e6e6",selectcolor="#202020",activebackground="#121212",activeforeground="#e6e6e6")
        self.control_keyboard_box.pack(pady=6)
        self.control_launch=tk.Button(self.control_panel,text="Abrir controle",command=self.launch_control,state="disabled")
        self.control_launch.pack(pady=8)
        self.image=tk.Canvas(root,bg="#121212",highlightthickness=0,borderwidth=0)
        self.image_item=self.image.create_image(0,0,anchor="center")
        self.image.bind("<Configure>",self.resized)
        self.root.bind("<F11>",lambda _event:self.toggle_fullscreen())
        self.root.bind("<Escape>",lambda _event:self.exit_fullscreen())
        self.manual_visible=False
        self.qr_ready=False
        self.last_error=None
        self.root.protocol("WM_DELETE_WINDOW",self.close)
        self.root.after(30,self.refresh)
        self.refresh_networks()

    def active_bridge_target(self):
        """Only an already authorized active operation, never pairing or launch."""
        if self.closing:return None
        s=self.session
        if s is not None and self.active_view and not s.stop_event.is_set() and not s.expired():
            return s
        if s is None and self.control.state=="active":
            return self.control.runner
        return None

    def revoke_bridge(self):
        self.bridge_target=None
        self.bridge.close()

    def toggle_bridge(self):
        if self.bridge.active():
            self.revoke_bridge()
            self.refresh_bridge()
            return
        target=self.active_bridge_target()
        if target is None:return
        from tkinter import messagebox
        confirmed=messagebox.askyesno("Autorizar ponte local por 15 minutos",
            "Permite que ferramentas autorizadas no mesmo PC consultem o estado, alternem a tela cheia do visualizador ou solicitem Encerrar. Não permite tocar, digitar, abrir aplicativos do celular, iniciar sessões ou acessar credenciais. A autorização termina após 15 minutos, ao encerrar a sessão ou ao revogar. Outros processos da sua própria conta Windows também podem acessar esta ponte. Autorizar agora?",
            parent=self.root,default="no")
        if not confirmed or self.active_bridge_target() is not target:return
        try:
            self.bridge.start()
            self.bridge_target=target
        except (BridgeError,OSError):
            self.revoke_bridge()
            messagebox.showerror("Ponte local","Não foi possível autorizar a ponte local. Nenhuma nova autorização ativa.",parent=self.root)
        self.refresh_bridge()

    def bridge_command(self,command,value):
        # The CLI capability is bound to this exact already active operation.
        if not self.bridge.active() or self.bridge_target is None or self.active_bridge_target() is not self.bridge_target:
            raise BridgeError("Sessão não autorizada")
        state="viewing" if self.session is not None else "control"
        if command=="status":
            return {"state":state,"fullscreen":bool(self.fullscreen) if state=="viewing" else False}
        if command=="fullscreen" and value in ("on","off") and state=="viewing":
            desired=value=="on"
            if self.fullscreen!=desired:self.toggle_fullscreen()
            if self.fullscreen!=desired:raise BridgeError("Tela cheia indisponível")
            return {"fullscreen":bool(self.fullscreen)}
        if command=="stop" and value is None:
            # Invalidate this lease before initiating shutdown. The bridge itself
            # sends the terminal acknowledgment and revokes its listener.
            self.bridge_target=None
            self.stop(revoke_bridge=False)
            return {"stop_requested":True}
        raise BridgeError("Ação não permitida nesta sessão")

    def refresh_bridge(self):
        # Called on the Tk owner thread; no UI action from the socket thread.
        if self.bridge.active():
            if self.bridge_target is None or self.active_bridge_target() is not self.bridge_target:
                self.revoke_bridge()
            else:
                self.bridge.poll(self.bridge_command)
        elif self.bridge_target is not None:
            self.revoke_bridge()
        active=self.bridge.active()
        if active:
            remaining=max(0,int(self.bridge.remaining()))
            self.bridge_button.config(text=f"Ponte ativa {remaining//60:02d}:{remaining%60:02d} • Revogar",state="normal")
        else:
            self.bridge_button.config(text="Autorizar ponte local",state="normal" if self.active_bridge_target() is not None else "disabled")

    def resized(self,event):
        if self.active_view:
            self.image.coords(self.image_item,event.width//2,event.height//2)
            self.resize_pending=True

    def show_video(self):
        if self.active_view:return
        self.clear_pairing()
        self.setup.pack_forget()
        self.image.pack(fill="both",expand=True)
        self.active_view=True
        self.resize_pending=True

    def show_setup(self):
        if not self.active_view:return
        self.image.pack_forget()
        self.setup.pack(fill="both",expand=True)
        self.active_view=False

    def toggle_fullscreen(self):
        desired=not self.fullscreen
        try:
            self.root.attributes("-fullscreen",desired)
        except tk.TclError:return
        self.fullscreen=desired
        self.full_button.config(text="Sair da tela cheia" if desired else "Tela cheia")

    def exit_fullscreen(self):
        if self.fullscreen:self.toggle_fullscreen()

    def current_frame(self,s):
        return (self.session is s and not s.stop_event.is_set() and
                self.source_epoch == s.epoch)

    def draw_frame(self,s):
        if self.source_frame is None or not self.active_view:return
        with s.lock:
            if not self.current_frame(s):
                self.clear_video();return
        width,height=self.image.winfo_width(),self.image.winfo_height()
        if width<2 or height<2:return
        scaled=scale_ppm(self.source_frame,width,height)
        if scaled is None:return
        with s.lock:
            if not self.current_frame(s):
                self.clear_video();return
        photo=tk.PhotoImage(data=scaled,format="PPM")
        # Do not install stale images after CONFIG advances the epoch.
        with s.lock:
            if not self.current_frame(s):
                self.clear_video();return
            self.image.coords(self.image_item,width//2,height//2)
            self.image.itemconfigure(self.image_item,image=photo)
            self.photo=photo
            self.resize_pending=False

    def refresh_networks(self):
        if self.discovering or self.session is not None or self.local_busy():return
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
        if self.session is not None or self.local_busy():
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

    def update_duration_label(self):
        self.start_button.config(text="Gerar QR · Sem limite" if self.unlimited.get() else "Gerar QR · 15 min")

    def reset_duration_choice(self):
        self.unlimited.set(True)
        self.update_duration_label()
        self.duration_check.config(state="normal")

    def local_busy(self):
        # Tests of isolated network helpers may construct Viewer without widgets.
        return getattr(self,"control",None) is not None and self.control.state!="idle"

    def open_control(self):
        if self.session is not None or self.local_busy() or self.closing:return
        # No ADB invocation or runner construction until this explicit action.
        try:
            from local_control import LocalControl
            if not self.control.discover(LocalControl):return
        except Exception:
            self.status.config(text="Controle local indisponível.")
            return
        self.start_button.config(state="disabled")
        self.duration_check.config(state="disabled")
        self.network_button.config(state="disabled")
        self.control_button.config(state="disabled")
        self.setup.pack_forget()
        self.control_panel.pack(fill="both",expand=True)
        self.control_device.config(values=[],state="disabled")
        self.control_device.set("")
        self.control_keyboard.set(False)
        self.control_keyboard_box.config(state="normal")
        self.control_launch.config(state="disabled")
        self.status.config(text="Controle local • consultando aparelhos")

    def launch_control(self):
        if self.session is not None or self.control.state!="choose" or self.closing:return
        index=self.control_device.current()
        if not 0<=index<len(self.control.devices):return
        device=self.control.devices[index]
        try:size=int(self.control_resolution.get());fps=int(self.control_fps.get());keyboard=bool(self.control_keyboard.get())
        except ValueError:return
        from tkinter import messagebox
        confirmed=messagebox.askyesno("Autorizar controle local",
            f"Aparelho escolhido: {device.label}.\n\nO scrcpy abre uma janela separada com controle de ponteiro em todo o aparelho escolhido. "
            f"Teclado do PC: {'ativado para entrada manual' if keyboard else 'desativado'}. Áudio e gamepad ficam desativados. "
            "A confiança ADB permanece mesmo após encerrar. A sincronização automática "
            "da área de transferência está desativada, mas atalhos manuais e arrastar arquivos "
            "ainda podem transferir dados: não use esses recursos.\n\n"
            "Autorize apenas seu próprio aparelho, sem acessar senhas ou códigos durante a sessão. "
            "Deseja abrir o controle agora?",parent=self.root,default="no")
        if not confirmed or self.closing or self.session is not None:return
        if self.control.start(device,size,fps,confirmed,keyboard):
            self.control_device.config(state="disabled")
            self.control_resolution.config(state="disabled")
            self.control_fps.config(state="disabled")
            self.control_keyboard_box.config(state="disabled")
            self.control_launch.config(state="disabled")
            self.status.config(text="Controle local • iniciando")

    def refresh_control(self):
        if not self.local_busy():return
        for event in self.control.tick():
            if event in ("devices","discover_error"):
                devices=self.control.devices
                self.control_device.config(values=[d.label for d in devices],state="readonly")
                self.control_device.set("") # Never auto-select.
                self.control_launch.config(state="normal" if devices else "disabled")
                self.status.config(text="Escolha o aparelho" if devices else "Nenhum aparelho autorizado disponível")
                if event=="discover_error" and self.control.last_error:
                    from tkinter import messagebox
                    messagebox.showerror("Controle local",self.control.last_error,parent=self.root)
            elif event=="active":
                self.status.config(text="Controle local • janela separada")
            elif event=="start_error":
                self.status.config(text="Falha no controle • encerrando")
                if self.control.last_error:
                    from tkinter import messagebox
                    messagebox.showerror("Controle local",self.control.last_error,parent=self.root)
            elif event=="child_ended":
                self.status.config(text="Controle local • encerrando")
            elif event=="stop_failed":
                self.status.config(text="Falha ao encerrar • tente Encerrar novamente")
            elif event=="stopped":
                self.control_panel.pack_forget()
                self.control_device.config(values=[],state="disabled")
                self.control_device.set("")
                self.control_resolution.config(state="readonly")
                self.control_fps.config(state="readonly")
                self.control_keyboard.set(False)
                self.control_keyboard_box.config(state="normal")
                self.control_launch.config(state="disabled")
                self.setup.pack(fill="both",expand=True)
                self.reset_duration_choice()
                self.start_button.config(state="normal")
                self.network_button.config(state="disabled" if self.discovering else "normal")
                self.control_button.config(state="normal")
                self.status.config(text="Controle local encerrado")
                if self.pending_network is not None:
                    pending=self.pending_network;self.pending_network=None
                    self.apply_network_discovery(*pending)
                    self.status.config(text="Controle local encerrado")

    def start(self):
        if self.session is not None or self.local_busy() or self.closing:return
        try: self.session=Session(self.choices.get(self.ip.get().strip(),self.ip.get().strip()),int(self.unlimited.get()))
        except ValueError:
            self.status.config(text="IPv4 privado inválido.")
            return
        self.start_button.config(state="disabled")
        self.control_button.config(state="disabled")
        self.duration_check.config(state="disabled")
        self.network_button.config(state="disabled")
        self.last_error=None;self.qr_ready=False
        self.status.config(text=self.session.mode_label+" • Preparando…")
        self.session.start()

    def render_qr(self,s):
        matrix=qr_matrix(pairing_payload(s.ip,s.fingerprint,s.token,s.mode))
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
            self.text(f"IP: {s.ip}\nCertificado: {s.fingerprint}\nCódigo único: {s.token}\nDuração: {s.mode_label}")
            self.pair_info.pack(padx=12,pady=8);self.manual_visible=True
            self.manual_button.config(text="Ocultar dados manuais")

    def clear_pairing(self):
        self.text("");self.pair_info.pack_forget();self.qr_canvas.delete("all");self.qr_canvas.pack_forget()
        self.manual_visible=False;self.qr_ready=False;self.manual_button.config(state="disabled",text="Mostrar dados manuais")

    def clear(self):
        self.clear_pairing()
        self.clear_video()

    def clear_video(self):
        self.image.itemconfigure(self.image_item,image="")
        self.photo=None
        self.source_frame=None
        self.source_epoch=None
        self.resize_pending=False

    def stop(self,revoke_bridge=True):
        if revoke_bridge and getattr(self,"bridge",None) is not None:self.revoke_bridge()
        if self.local_busy():
            self.control.stop()
            self.control_launch.config(state="disabled")
            self.status.config(text="Controle local • encerrando")
            return
        if self.session:
            self.session.stop()
            self.status.config(text="Encerrando…")
        self.clear()

    def close(self):
        self.closing=True
        self.stop()
        if not self.local_busy():self.root.destroy()

    def refresh(self):
        self.refresh_control()
        if self.closing and not self.local_busy():
            self.root.destroy()
            return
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
                    self.show_video()
                    self.status.config(text=s.mode_label+" • Conectado")
                elif event=="error":
                    self.last_error=detail;self.status.config(text="Falha de conexão: "+detail)
                elif event=="ended":
                    self.clear()
                    self.show_setup()
                    self.exit_fullscreen()
                    terminal_text="Falha: "+self.last_error+". Gere outro QR." if self.last_error else "Sessão encerrada. Gere outro QR."
                    self.status.config(text=terminal_text)
                    self.session=None
                    self.reset_duration_choice()
                    self.start_button.config(state="normal")
                    self.control_button.config(state="normal")
                    self.network_button.config(state="disabled" if self.discovering else "normal")
                    if self.pending_network is not None:
                        pending=self.pending_network;self.pending_network=None
                        # Apply discovery only to the next session, not to the session that ended.
                        self.apply_network_discovery(*pending)
                        self.status.config(text=terminal_text)
            if self.session is s and s.expired():self.stop()
            if self.session is s and s.stop_event.is_set():self.clear()
            if self.session is s and not s.stop_event.is_set():
                if s.token and s.pair_deadline:
                    remaining=max(0,int(s.pair_deadline-time.monotonic()))
                    self.status.config(text=f"{s.mode_label} • {'Escaneie' if self.qr_ready else 'Dados manuais'} • {remaining//60:02d}:{remaining%60:02d}")
                    if remaining<=0:self.stop()
                elif not s.token and (self.manual_visible or self.qr_ready):self.clear_pairing()
                with s.lock:
                    if self.source_frame is not None and not self.current_frame(s):
                        self.clear_video()
                        self.status.config(text=s.mode_label+" • Reconfigurando")
                    try:
                        self.source_epoch,self.source_frame=s.frames.get_nowait()
                        self.resize_pending=True
                        self.status.config(text=s.mode_label+" • Vídeo ativo")
                    except queue.Empty: pass
                if self.resize_pending and self.source_frame is not None:
                    try:self.draw_frame(s)
                    except Exception:
                        self.last_error="Falha na visualização"
                        self.stop()
        self.refresh_bridge()
        self.root.after(30,self.refresh)

if __name__ == "__main__":
    import tkinter as tk
    from tkinter import ttk
    window=tk.Tk()
    style=ttk.Style(window)
    style.theme_use("clam")
    style.configure("TCombobox",fieldbackground="#202020",background="#282828",foreground="#e6e6e6")
    window.option_add("*Button.background","#262626")
    window.option_add("*Button.foreground","#e6e6e6")
    window.option_add("*Button.activeBackground","#3a3a3a")
    window.option_add("*Button.activeForeground","#ffffff")
    window.option_add("*TCombobox*Listbox.background","#202020")
    window.option_add("*TCombobox*Listbox.foreground","#e6e6e6")
    Viewer(window)
    window.mainloop()
