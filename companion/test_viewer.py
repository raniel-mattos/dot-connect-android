import socket, struct, threading, time, unittest, tempfile, ssl, subprocess, shutil, hashlib
from pathlib import Path
from viewer import private_ip, pair, receive_frame, MAX_FRAME, PAIR_WINDOW, pairing_payload, qr_matrix, normalize_networks, default_network

class ProtocolTest(unittest.TestCase):
    def test_network_choice(self):
        rows=normalize_networks([("Ethernet","192.168.1.2"),("Wi-Fi","192.168.1.3"),("Duplicate","192.168.1.3"),("Public","8.8.8.8")])
        self.assertEqual(len(rows),2)
        self.assertEqual(default_network(rows),("Wi-Fi","192.168.1.3"))
        self.assertIsNone(default_network([("Ethernet","192.168.1.2"),("VPN","10.0.0.1")]))
        self.assertIsNone(default_network([("Wi-Fi","192.168.1.2"),("Wi-Fi 2","192.168.1.3")]))
        self.assertEqual(default_network([("Ethernet","10.0.0.1")]),("Ethernet","10.0.0.1"))
    def test_pairing_payload_and_matrix(self):
        payload=pairing_payload("192.168.1.236","a"*64,"b"*64)
        self.assertEqual(payload,"dotconnect:1:192.168.1.236:"+("a"*64)+":"+("b"*64))
        self.assertEqual(PAIR_WINDOW,300)
        m=qr_matrix(payload)
        self.assertEqual(len(m),len(m[0]));self.assertGreater(len(m),21)
        self.assertFalse(any(m[0]))
        for ip,pin,token in [("8.8.8.8","a"*64,"b"*64),("host.test","a"*64,"b"*64),("192.168.1.2","a"*63,"b"*64),("192.168.1.2","a"*64,"g"*64)]:
            with self.assertRaises(ValueError):pairing_payload(ip,pin,token)

    def test_private_addresses(self):
        for x in ("10.1.2.3","172.16.0.1","172.31.255.254","192.168.1.1"):
            self.assertTrue(private_ip(x))
        for x in ("127.0.0.1","8.8.8.8","0.0.0.0","169.254.1.1","172.32.0.1","192.168.001.1","example.org","::1"):
            self.assertFalse(private_ip(x))
    def test_token(self):
        for supplied in (b"a"*64, b"b"*64):
            left,right=socket.socketpair()
            with left,right:
                right.sendall(supplied)
                if supplied==b"a"*64:
                    pair(left,"a"*64,time.monotonic()+1)
                    self.assertEqual(right.recv(1),b"\x01")
                else:
                    with self.assertRaises(PermissionError): pair(left,"a"*64,time.monotonic()+1)
    def test_frame_bound(self):
        left,right=socket.socketpair()
        with left,right:
            right.sendall(struct.pack(">I",MAX_FRAME+1))
            with self.assertRaises(ValueError):receive_frame(left,time.monotonic()+1)
    def test_bad_png(self):
        left,right=socket.socketpair()
        with left,right:
            right.sendall(struct.pack(">I",8)+b"not-a-pn")
            with self.assertRaises(ValueError):receive_frame(left,time.monotonic()+1)
    def test_eof(self):
        left,right=socket.socketpair()
        with left:
            right.close()
            with self.assertRaises(EOFError):receive_frame(left,time.monotonic()+1)
    @unittest.skipUnless(shutil.which("openssl"), "OpenSSL unavailable")
    def test_tls_pairing_and_frame(self):
        with tempfile.TemporaryDirectory() as temp:
            cert,key=Path(temp)/"cert",Path(temp)/"key"
            subprocess.run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-keyout",str(key),"-out",str(cert),"-days","1","-subj","/CN=localhost"],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
            server=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            server.minimum_version=ssl.TLSVersion.TLSv1_2
            server.load_cert_chain(cert,key)
            client=ssl.create_default_context(cafile=str(cert))
            client.minimum_version=ssl.TLSVersion.TLSv1_2
            received=[]
            frame=bytes.fromhex("89504e470d0a1a0a0000000d494844520000000100000001")+b"\x00"*9
            left,right=socket.socketpair()
            def work():
                with server.wrap_socket(left,server_side=True) as sock:
                    pair(sock,"a"*64,time.monotonic()+5)
                    for _ in range(3):
                        received.append(receive_frame(sock,time.monotonic()+5))
                        sock.sendall(b"\x01")
            thread=threading.Thread(target=work);thread.start()
            with client.wrap_socket(right,server_hostname="localhost") as sock:
                self.assertEqual(hashlib.sha256(sock.getpeercert(binary_form=True)).hexdigest(),hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest())
                sock.sendall(b"a"*64)
                self.assertEqual(sock.recv(1),b"\x01")
                for _ in range(3):
                    sock.sendall(struct.pack(">I",len(frame))+frame)
                    self.assertEqual(sock.recv(1),b"\x01")
            thread.join(5)
            self.assertEqual(received,[frame,frame,frame])
if __name__ == "__main__": unittest.main()
