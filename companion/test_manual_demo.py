import socket
import unittest
from manual_demo import ManualDemo,request_frame,receive_exact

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
