import hashlib, socket, ssl, struct, subprocess, tempfile, time, threading, unittest, shutil
from fractions import Fraction
from unittest.mock import patch, Mock
import viewer
from pathlib import Path
from viewer import private_ip, pairing_payload, qr_matrix, Session, PAIR_WINDOW, MAX_SESSION
from h264_decoder import (_load_av,pair, receive_record, HEADER, MAGIC, MAX_FRAME, MAX_CONFIG,
                          CONFIG,KEY,DELTA,HEARTBEAT,Decoder,split_nals,sps_dimensions,MAX_PTS,MAX_PTS_UNLIMITED)

def fixture(width=320,height=720,start_pts=0):
    av=_load_av()
    enc=av.CodecContext.create("libx264","w")
    enc.width=width;enc.height=height;enc.pix_fmt="yuv420p"
    enc.time_base=Fraction(1,20);enc.framerate=Fraction(20,1)
    enc.options={"preset":"ultrafast","tune":"zerolatency","profile":"baseline","x264-params":"keyint=2:min-keyint=2:scenecut=0:repeat-headers=1"}
    enc.open()
    records=[]
    for i in range(5):
        f=av.VideoFrame(width,height,"yuv420p");f.pts=i
        for j,plane in enumerate(f.planes):plane.update(bytes([32+i*12 if j==0 else 128])*plane.buffer_size)
        for packet in enc.encode(f):
            data=bytes(packet);pts=start_pts+i*50000
            if packet.is_keyframe:
                config=b"".join(b"\x00\x00\x00\x01"+n for n in split_nals(data) if n[0]&31 in (7,8))
                records.append((CONFIG,0,config));records.append((KEY,pts,data))
            else:records.append((DELTA,pts,data))
    return records

def pack_record(kind,pts,data):return HEADER.pack(kind,len(data),pts)+data

class ProtocolTest(unittest.TestCase):
    def test_qr(self):
        payload=pairing_payload("192.168.1.2","a"*64,"b"*64)
        self.assertTrue(payload.startswith("dotconnect:3:0:"))
        self.assertTrue(pairing_payload("192.168.1.2","a"*64,"b"*64,1).startswith("dotconnect:3:1:"))
        for mode in (-1,2,True,"1"):
            with self.assertRaises(ValueError):pairing_payload("192.168.1.2","a"*64,"b"*64,mode)
        self.assertGreater(len(qr_matrix(payload)),21)
        for ip in ("8.8.8.8","127.0.0.1","0.0.0.0","host.local"):
            with self.assertRaises(ValueError):pairing_payload(ip,"a"*64,"b"*64)

    def test_token_version_mode_and_expiry(self):
        for data,mode,ok in [
            (MAGIC+b"a"*64+b"\x00",0,True),
            (MAGIC+b"a"*64+b"\x01",1,True),
            (MAGIC+b"a"*64+b"\x01",0,False),
            (MAGIC+b"a"*64+b"\x00",1,False),
            (MAGIC+b"a"*64+b"\x02",1,False),
            (MAGIC+b"b"*64+b"\x01",1,False),
            (b"DCV2"+b"a"*64,0,False),
            (b"a"*64,0,False)]:
            left,right=socket.socketpair()
            with left,right:
                right.sendall(data)
                if ok:
                    pair(left,"a"*64,time.monotonic()+1,mode)
                    self.assertEqual(right.recv(1),b"\x01")
                else:
                    with self.assertRaises(PermissionError): pair(left,"a"*64,time.monotonic()+1,mode)
                    right.setblocking(False)
                    with self.assertRaises(BlockingIOError):right.recv(1)
        for mode in (0,1):
            left,right=socket.socketpair()
            with left,right:
                right.sendall(MAGIC+b"a"*64+bytes((mode,)))
                with self.assertRaises(TimeoutError):pair(left,"a"*64,time.monotonic()-1,mode)
                right.setblocking(False)
                with self.assertRaises(BlockingIOError):right.recv(1)
        self.assertEqual(PAIR_WINDOW,300)
        self.assertEqual(MAX_SESSION,900)

    def test_mode_pts_bounds_and_real_decode(self):
        future=MAX_PTS+50000
        for mode,limit in ((0,MAX_PTS),(1,MAX_PTS_UNLIMITED)):
            for pts in (limit,limit+1):
                left,right=socket.socketpair()
                with left,right:
                    right.sendall(HEADER.pack(KEY,1,pts)+b"a")
                    if pts>limit:
                        with self.assertRaises(ValueError):receive_record(left,time.monotonic()+1,mode)
                    else:self.assertEqual(receive_record(left,time.monotonic()+1,mode),(KEY,pts,b"a"))
            d=Decoder(mode=mode)
            d.process(*self.records[0])
            if mode==0:
                with self.assertRaises(ValueError):d.process(KEY,future,self.records[1][2])
            else:
                self.assertIsNotNone(d.process(KEY,future,self.records[1][2]))
                self.assertIsNotNone(d.process(DELTA,future+50000,self.records[2][2]))
                with self.assertRaises(ValueError):d.process(DELTA,MAX_PTS_UNLIMITED+1,self.records[2][2])

    def test_gui_default_is_visible_and_requires_explicit_start(self):
        tk=Mock(); ttk=Mock(); root=Mock()
        def boolean_var(value):
            state={"value":value};var=Mock()
            var.get.side_effect=lambda:state["value"]
            var.set.side_effect=lambda new:state.update(value=new)
            return var
        tk.BooleanVar.side_effect=boolean_var
        with patch.object(viewer,"tk",tk,create=True), patch.object(viewer,"ttk",ttk,create=True), \
             patch.object(viewer.Viewer,"refresh_networks"),patch.object(viewer,"Session") as session:
            v=viewer.Viewer(root)
            self.assertTrue(v.unlimited.get())
            session.assert_not_called()
            self.assertFalse(v.control_keyboard.get())
            self.assertEqual(tk.Checkbutton.call_count,2)
            duration_box=next(c for c in tk.Checkbutton.call_args_list if c.kwargs.get("text")=="Sem limite de duração")
            self.assertEqual(duration_box.kwargs["command"],v.update_duration_label)
            qr_call=next(c for c in tk.Button.call_args_list if c.kwargs.get("text")=="Gerar QR · Sem limite")
            self.assertEqual(qr_call.kwargs["command"],v.start)
            v.unlimited.set(False)
            v.update_duration_label()
            v.start_button.config.assert_called_with(text="Gerar QR · 15 min")
            session.assert_not_called()
            v.reset_duration_choice()
            self.assertTrue(v.unlimited.get())
            v.start_button.config.assert_called_with(text="Gerar QR · Sem limite")
            session.assert_not_called()
            v.ip.get.return_value="192.168.1.2"
            v.start()
            session.assert_called_once_with("192.168.1.2",1)
            session.return_value.start.assert_called_once()

    def test_duration_deadline_and_unlimited_stop(self):
        finite=Session("192.168.1.2")
        forever=Session("192.168.1.2",1)
        self.assertEqual(finite.mode,0)
        self.assertEqual(forever.mode,1)
        finite.session_deadline=901
        with patch("viewer.time.monotonic",return_value=900):
            self.assertEqual(finite.operation_deadline(),901)
            self.assertEqual(forever.operation_deadline(),905)
        with patch("viewer.time.monotonic",return_value=1000):
            self.assertTrue(finite.expired())
            self.assertFalse(forever.expired())
            self.assertEqual(forever.operation_deadline(),1005)
        self.assertTrue(forever.publish(b"frame"))
        forever.stop()
        self.assertTrue(forever.frames.empty())
        self.assertFalse(forever.publish(b"later"))

    def test_header_bounds(self):
        for header in (HEADER.pack(5,1,0),HEADER.pack(KEY,MAX_FRAME+1,0),
                       HEADER.pack(CONFIG,MAX_CONFIG+1,0),HEADER.pack(CONFIG,1,1),
                       HEADER.pack(HEARTBEAT,1,0),HEADER.pack(HEARTBEAT,0,1),
                       HEADER.pack(KEY,0,0),HEADER.pack(DELTA,1,1<<63)):
            left,right=socket.socketpair()
            with left,right:
                right.sendall(header)
                with self.assertRaises(ValueError): receive_record(left,time.monotonic()+1)

    def test_truncation_and_deadline(self):
        for data in (b"",HEADER.pack(KEY,6,0)+b"abc",HEADER.pack(KEY,6,0)[:3]):
            left,right=socket.socketpair()
            with left,right:
                right.sendall(data);right.shutdown(socket.SHUT_WR)
                with self.assertRaises(EOFError): receive_record(left,time.monotonic()+1)
        left,right=socket.socketpair()
        with left,right:
            with self.assertRaises(TimeoutError):receive_record(left,time.monotonic()-1)

    def test_stop_queue(self):
        sess=Session("192.168.1.2")
        self.assertTrue(sess.publish(b"one"));self.assertTrue(sess.publish(b"two"))
        self.assertEqual(sess.frames.get_nowait(),(0,b"two"))
        sess.publish(b"one");sess.stop()
        self.assertTrue(sess.frames.empty())
        self.assertFalse(sess.publish(b"after stop"))

    @classmethod
    def setUpClass(cls):cls.records=fixture()

    def test_real_h264_and_recovery(self):
        d=Decoder(); outputs=[]
        for k,t,data in self.records:
            img=d.process(k,t,data)
            if img:outputs.append(img)
        self.assertEqual(len(outputs),5)
        self.assertTrue(all(i.startswith(b"P6\n320 720\n255\n") for i in outputs))
        d.clear()
        with self.assertRaises(ValueError):d.process(*next(record for record in self.records if record[0]==DELTA))
        # Lose a GOP, resync on next CONFIG+IDR. No deltas before that IDR.
        d=Decoder();d.process(*self.records[0]);d.process(*self.records[1])
        config=next(i for i,r in enumerate(self.records[2:],2) if r[0]==CONFIG)
        d.process(*self.records[config])
        with self.assertRaises(ValueError):d.process(*self.records[2])
        self.assertIsNotNone(d.process(*self.records[config+1]))

    def test_real_portrait_landscape_reconfigure(self):
        d=Decoder()
        sess=Session("192.168.1.2")
        sizes=[]
        for expected,records in ((b"P6\n320 720\n255\n",self.records),
                                 (b"P6\n720 320\n255\n",fixture(720,320,250000))):
            for kind,pts,payload in records:
                changed=kind==CONFIG and d.config!=payload
                image=d.process(kind,pts,payload)
                if changed:
                    self.assertTrue(sess.invalidate_frame())
                    self.assertTrue(sess.frames.empty())
                if image:
                    self.assertTrue(image.startswith(expected))
                    self.assertTrue(sess.publish(image))
                    sizes.append(expected)
        self.assertEqual(len(sizes),10)
        self.assertEqual(sess.epoch,2)
        self.assertEqual(sess.frames.get_nowait()[0],2)
        self.assertEqual(d.last_pts,450000)

    def test_hd_rotation_decode_and_fit(self):
        from display_fit import fit_size, ppm_size, scale_ppm
        d=Decoder()
        count=0
        configs=[]
        for w,h,start_pts in ((454,960,0),(1080,510,250000)):
            for kind,pts,data in fixture(w,h,start_pts):
                if kind==CONFIG and d.config!=data:configs.append(data)
                image=d.process(kind,pts,data)
                if image:
                    self.assertEqual(ppm_size(image)[:2],(w,h))
                    scaled=scale_ppm(image,1366,700)
                    self.assertEqual(ppm_size(scaled)[:2],fit_size(w,h,1366,700))
                    count+=1
        self.assertEqual(count,10)
        self.assertEqual(len(configs),2)
        self.assertNotEqual(configs[0],configs[1])
        self.assertEqual(d.last_pts,450000)

    def test_nal_pts_and_config_validation(self):
        d=Decoder()
        for k,t,data in [(HEARTBEAT,1,b""),(CONFIG,0,b"not h264"),(CONFIG,0,b"\x00\x00\x01\x67"),
                         (KEY,1,b"\x00\x00\x01\x65x")]:
            with self.assertRaises(ValueError):d.process(k,t,data)
        d.process(*self.records[0]);d.process(*self.records[1])
        with self.assertRaises(ValueError):d.process(KEY,0,self.records[1][2])
        with self.assertRaises(ValueError):d.process(DELTA,1,self.records[1][2])
        with self.assertRaises(ValueError):d.process(KEY,2,self.records[2][2])

    @unittest.skipUnless(shutil.which("openssl"), "OpenSSL unavailable")
    def test_real_tls_v3_and_decode(self):
        with tempfile.TemporaryDirectory() as temp:
            cert,key=Path(temp)/"cert",Path(temp)/"key"
            subprocess.run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-keyout",str(key),"-out",str(cert),"-days","1","-subj","/CN=localhost"],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
            server=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);server.minimum_version=ssl.TLSVersion.TLSv1_2;server.load_cert_chain(cert,key)
            client=ssl.create_default_context(cafile=str(cert));client.minimum_version=ssl.TLSVersion.TLSv1_2
            left,right=socket.socketpair();results=[];errors=[]
            def work():
                try:
                    with server.wrap_socket(left,server_side=True) as sock:
                        pair(sock,"a"*64,time.monotonic()+5)
                        d=Decoder()
                        for _ in self.records:
                            img=d.process(*receive_record(sock,time.monotonic()+5))
                            if img:results.append(len(img))
                            sock.sendall(b"\x01")
                except Exception as e:errors.append(type(e).__name__)
            thread=threading.Thread(target=work);thread.start()
            with client.wrap_socket(right,server_hostname="localhost") as sock:
                self.assertEqual(hashlib.sha256(sock.getpeercert(binary_form=True)).digest(),
                                 hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).digest())
                sock.sendall(MAGIC+b"a"*64+b"\x00");self.assertEqual(sock.recv(1),b"\x01")
                for rec in self.records:
                    sock.sendall(pack_record(*rec));self.assertEqual(sock.recv(1),b"\x01")
            thread.join(5)
            self.assertFalse(thread.is_alive());self.assertFalse(errors)
            self.assertEqual(len(results),5)
if __name__=="__main__":unittest.main()
