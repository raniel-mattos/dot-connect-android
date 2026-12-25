import hashlib
import shutil
import socket
import ssl
import time
import unittest
from unittest.mock import patch
from manual_demo import ManualDemo,request_frame,receive_exact,authorize_peer

class ManualDemoTests(unittest.TestCase):
    def test_protocol(self):
        self.assertEqual(request_frame(1,3),b"\0\0\0\1\3")
        for seq,op in ((0,1),(2147483647,1),(1,4),(1,-1)):
            with self.assertRaises(ValueError):request_frame(seq,op)
    def test_partial_read(self):
        left,right=socket.socketpair()
        try:
            left.sendall(b"12");left.sendall(b"345")
            self.assertEqual(receive_exact(right,5),b"12345")
            left.close()
            with self.assertRaises(OSError):receive_exact(right,1)
        finally:
            left.close();right.close()
    def test_no_commands_without_session(self):
        demo=ManualDemo("192.168.1.20")
        self.assertFalse(demo.click(1))
        demo.connected=True
        self.assertFalse(demo.click(0));self.assertFalse(demo.click(4))
        self.assertTrue(demo.click(1))
        self.assertFalse(demo.click(2))
        demo.stop()
        self.assertFalse(demo.click(3));self.assertTrue(demo.pending.empty())
        self.assertEqual(demo.token,b"")
    def test_public_address_rejected(self):
        with self.assertRaises(ValueError):ManualDemo("8.8.8.8")

    @unittest.skipUnless(shutil.which("openssl"),"OpenSSL fixture indisponível")
    def test_real_tls_loopback_ephemeral_fixture(self):
        # Isolated loopback only, no phone or real peer. Production still rejects loopback.
        with socket.socket() as reservation:
            reservation.bind(("127.0.0.1",0));port=reservation.getsockname()[1]
        demo=ManualDemo("192.168.1.20");demo.ip="127.0.0.1"
        with patch("manual_demo.PORT",port):
            demo.start()
            try:
                deadline=time.monotonic()+8
                while not demo.pin and demo.thread.is_alive() and time.monotonic()<deadline:time.sleep(0.02)
                self.assertTrue(demo.pin)
                token=demo.token
                # Only this temporary fixture certificate is trusted by explicit fingerprint.
                context=ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
                context.check_hostname=False;context.verify_mode=ssl.CERT_NONE
                context.minimum_version=ssl.TLSVersion.TLSv1_2
                with socket.create_connection(("127.0.0.1",port),timeout=3) as raw:
                    with context.wrap_socket(raw,server_hostname="DotConnectManualDemo") as peer:
                        self.assertEqual(hashlib.sha256(peer.getpeercert(binary_form=True)).hexdigest(),demo.pin)
                        peer.sendall(b"DCM1"+token)
                        self.assertEqual(receive_exact(peer,1),b"\x01")
                        deadline=time.monotonic()+3
                        while not demo.connected and time.monotonic()<deadline:time.sleep(0.01)
                        self.assertTrue(demo.click(2))
                        sequence=1
                        while True:
                            frame=receive_exact(peer,5)
                            self.assertEqual(frame[:4],request_frame(sequence,0)[:4])
                            peer.sendall(request_frame(sequence,1))
                            sequence+=1
                            if frame[4]==2:break
                            self.assertEqual(frame[4],0)
                            self.assertLess(sequence,5)
                        demo.stop()
                        self.assertFalse(demo.click(1))
                demo.thread.join(3)
                self.assertFalse(demo.thread.is_alive())
            finally:
                demo.stop();demo.thread.join(3)

    def test_deadline_and_wrong_token(self):
        token=b"x"*32
        self.assertTrue(authorize_peer(b"DCM1"+token,token,10,9))
        self.assertFalse(authorize_peer(b"DCM1"+token,token,10,10))
        self.assertFalse(authorize_peer(b"DCM1"+b"y"*32,token,10,1))
        self.assertFalse(authorize_peer(b"DCM1",b"",10,1))
        class SlowPeer:
            def settimeout(self,value):self.timeout=value
            def recv(self,count):return b"x"
        ticks=iter((0,3,6,9,12))
        with self.assertRaises(TimeoutError):receive_exact(SlowPeer(),4,10,lambda:next(ticks))
