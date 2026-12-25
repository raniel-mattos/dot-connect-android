import json
import os
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest.mock import patch
import command_bridge as cb


class BridgeTest(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.env=patch.dict(os.environ,{"LOCALAPPDATA" if os.name=="nt" else "DOT_CONNECT_BRIDGE_TEST_DIR":self.temp.name})
        self.env.start()
        self.bridge=cb.Bridge()
        self.calls=[]
        self.fullscreen=False

    def tearDown(self):
        self.bridge.close()
        a=self.bridge._activation
        if a is not None:a.thread.join(2.5)
        self.env.stop();self.temp.cleanup()

    def handler(self,command,value):
        self.calls.append((command,value,threading.get_ident()))
        if command=="status":return {"state":"viewing","fullscreen":self.fullscreen}
        if command=="fullscreen":
            self.fullscreen=value=="on"
            return {"fullscreen":self.fullscreen}
        if command=="stop":
            self.assertTrue(self.bridge.active())
            return {"stop_requested":True}
        raise AssertionError(command)

    def cli(self,*args,poll=True):
        child=subprocess.Popen([sys.executable,str(Path(__file__).with_name("bridge_cli.py")),*args],
            stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
        deadline=time.monotonic()+4
        while child.poll() is None and time.monotonic()<deadline:
            if poll:self.bridge.poll(self.handler)
            time.sleep(.005)
        try:out,err=child.communicate(timeout=.3)
        except subprocess.TimeoutExpired:
            child.kill();out,err=child.communicate()
            self.fail("CLI did not finish")
        return child.returncode,out,err

    def raw(self,msg=None,raw=None,poll=True):
        desc=cb.read_descriptor()
        result=[]
        def run():
            try:
                with socket.create_connection(("127.0.0.1",desc["port"]),timeout=1) as sock:
                    end=time.monotonic()+2
                    if raw is not None:sock.sendall(raw)
                    else:cb._send(sock,msg,end)
                    sock.shutdown(socket.SHUT_WR)
                    result.append(cb._receive(sock,end))
            except (OSError,TimeoutError,EOFError):pass
        t=threading.Thread(target=run);t.start()
        until=time.monotonic()+3
        while t.is_alive() and time.monotonic()<until:
            if poll:self.bridge.poll(self.handler)
            time.sleep(.005)
        t.join(.1)
        self.assertFalse(t.is_alive())
        return result

    def msg(self,**changes):
        d=cb.read_descriptor()
        msg={"v":cb.VERSION,"instance":d["instance"],"id":cb.secrets.token_hex(16),"command":"status","value":None}
        msg.update(changes)
        return cb._signed(d["token"],cb.REQUEST_DOMAIN,msg)

    def test_real_cli_explicit_activation_and_terminal_stop(self):
        self.assertFalse(self.bridge.active())
        self.assertNotEqual(self.cli("status")[0],0)
        self.assertTrue(self.bridge.start())
        self.assertTrue(self.bridge.active())
        self.assertGreaterEqual(self.bridge.remaining(),898)
        if os.name=="nt":
            desc=cb.read_descriptor()
            self.assertNotIn(desc["token"].encode(),cb._path().read_bytes())
        else:self.assertEqual(cb._path().stat().st_mode&0o777,0o600)
        self.assertEqual(self.bridge._activation.listener.getsockname()[0],"127.0.0.1")
        rc,out,err=self.cli("status")
        self.assertEqual((rc,json.loads(out),err),(0,{"state":"viewing","fullscreen":False},""))
        rc,out,err=self.cli("fullscreen","on")
        self.assertEqual((rc,json.loads(out),err),(0,{"fullscreen":True},""))
        self.assertTrue(all(item[2]==threading.get_ident() for item in self.calls))
        d=cb.read_descriptor()
        rc,out,err=self.cli("stop")
        self.assertEqual((rc,json.loads(out),err),(0,{"stop_requested":True},""))
        self.assertFalse(self.bridge.active());self.assertFalse(cb._path().exists())
        self.assertNotEqual(self.cli("status")[0],0)
        self.assertNotIn(d["token"],out+err)
        self.assertEqual(len(self.calls),3)

    def test_unauthorized_unknown_schema_malformed_and_replay(self):
        self.bridge.start()
        for msg in ({**self.msg(),"mac":"0"*64},self.msg(token="0"*64),{**self.msg(),"command":"stop"},{**self.msg(command="fullscreen",value="on"),"value":"off"},self.msg(instance="0"*32),self.msg(command="shell"),
                    self.msg(value="on"),self.msg(v=True),self.msg(extra=True),
                    self.msg(command="fullscreen",value="toggle")):
            self.assertEqual(self.raw(msg),[])
        for raw in (cb.FRAME.pack(cb.MAX_MESSAGE+1),cb.FRAME.pack(0),cb.FRAME.pack(2)+b"\xff\xff",
                    cb.FRAME.pack(10)+b"{}",cb.FRAME.pack(13)+b'{"v":1,"v":1}'):
            self.assertEqual(self.raw(raw=raw),[])
        self.assertEqual(self.calls,[])
        valid=self.msg()
        self.assertEqual(len(self.raw(valid)),1)
        self.assertEqual(self.raw(valid),[])
        self.assertEqual(len(self.calls),1)

    def test_fake_endpoint_cannot_read_token_or_forge_response(self):
        self.bridge.start()
        old=cb.read_descriptor()
        self.bridge.close();self.bridge._activation.thread.join(2.5)
        # Emulate a stale descriptor whose endpoint has been taken over: retain
        # the prior capability/instance, point it at a separately bound fake endpoint.
        # The fake endpoint learns the nonce,
        # but cannot manufacture a response MAC without the out-of-band token.
        with socket.socket(socket.AF_INET,socket.SOCK_STREAM) as fake:
            fake.bind(("127.0.0.1",0));old["port"]=fake.getsockname()[1]
            fake.listen(1);fake.settimeout(3)
            cb._write_descriptor(cb._path(),old)
            captured=[]
            def answer():
                with fake.accept()[0] as sock:
                    deadline=time.monotonic()+2
                    msg=cb._receive(sock,deadline)
                    captured.append(msg)
                    reply={k:msg[k] for k in cb.REQUEST_FIELDS}
                    reply.update(ok=True,result={"state":"viewing","fullscreen":False},mac=msg["mac"])
                    cb._send(sock,reply,deadline) # reflected request MAC, wrong domain
            thread=threading.Thread(target=answer);thread.start()
            rc,out,err=self.cli("status",poll=False)
            thread.join(3)
            self.assertFalse(thread.is_alive())
            self.assertEqual(len(captured),1)
            self.assertNotIn("token",captured[0])
            self.assertNotIn(old["token"],json.dumps(captured[0]))
            self.assertNotEqual(rc,0)
            self.assertEqual(out,"")
            self.assertNotIn(old["token"],err)
            cb._path().unlink()

    def test_result_mac_and_request_binding(self):
        self.bridge.start()
        desc=cb.read_descriptor()
        body={k:v for k,v in self.msg().items() if k!="mac"}
        result={**body,"ok":True,"result":{"state":"viewing","fullscreen":False}}
        signed=cb._signed(desc["token"],cb.REPLY_DOMAIN,result)
        self.assertEqual(cb._verify(desc["token"],cb.REPLY_DOMAIN,signed,cb.REPLY_FIELDS),result)
        for altered in ({**signed,"command":"stop"},{**signed,"id":"0"*32},
                        {**signed,"result":{"state":"viewing","fullscreen":True}}):
            with self.assertRaises(cb.BridgeError):cb._verify(desc["token"],cb.REPLY_DOMAIN,altered,cb.REPLY_FIELDS)
        # A legitimately signed response to a different request still cannot satisfy
        # the CLI's random request nonce and exact command/value echo.
        for change in ({"command":"stop"},{"value":"off"},{"id":"0"*32}):
            class FakeSocket:
                def __enter__(self):return self
                def __exit__(self,*_args):pass
            captured={}
            def capture(_sock,msg,_deadline):
                captured.update(msg)
            def respond(_sock,_deadline):
                echo={k:captured[k] for k in cb.REQUEST_FIELDS}
                echo.update(change)
                echo.update(ok=True,result={"state":"viewing","fullscreen":False})
                return cb._signed(desc["token"],cb.REPLY_DOMAIN,echo)
            with patch.object(cb.socket,"create_connection",return_value=FakeSocket()), \
                 patch.object(cb,"_send",side_effect=capture),patch.object(cb,"_receive",side_effect=respond):
                with self.assertRaises(cb.BridgeError):cb.request("status")

    def test_expired_and_revoked_pending_not_dispatched(self):
        self.bridge.start()
        a=self.bridge._activation
        msg=self.msg()
        s=socket.create_connection(("127.0.0.1",a.descriptor["port"]),timeout=1)
        try:
            cb._send(s,msg,time.monotonic()+1)
            until=time.monotonic()+1
            while a.pending.empty() and time.monotonic()<until:time.sleep(.005)
            self.assertFalse(a.pending.empty())
            a.deadline=time.monotonic()-1
            self.bridge.poll(self.handler)
            self.assertFalse(self.bridge.active())
            self.assertEqual(self.calls,[])
        finally:s.close()

    def test_request_timeout_and_explicit_revocation_do_not_dispatch_late(self):
        self.bridge.start()
        a=self.bridge._activation
        child=subprocess.Popen([sys.executable,str(Path(__file__).with_name("bridge_cli.py")),"fullscreen","on"],
                               stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
        out,err=child.communicate(timeout=4)
        self.assertNotEqual(child.returncode,0)
        self.bridge.poll(self.handler)
        self.assertEqual(self.calls,[])
        self.assertTrue(self.bridge.active())
        s=socket.create_connection(("127.0.0.1",a.descriptor["port"]),timeout=1)
        try:
            cb._send(s,self.msg(),time.monotonic()+1)
            until=time.monotonic()+1
            while a.pending.empty() and time.monotonic()<until:time.sleep(.005)
            self.assertFalse(a.pending.empty())
            self.bridge.close()
            self.bridge.poll(self.handler)
            self.assertEqual(self.calls,[])
            self.assertFalse(self.bridge.active())
        finally:s.close()

    def test_descriptor_exclusivity_stale_instance_and_old_capability(self):
        self.bridge.start()
        old=self.msg()
        other=cb.Bridge()
        with self.assertRaises(cb.BridgeError):other.start()
        self.assertEqual(cb.read_descriptor()["instance"],old["instance"])
        self.bridge.close()
        self.bridge._activation.thread.join(2.5)
        self.assertFalse(cb._path().exists())
        self.bridge.start()
        self.assertNotEqual(cb.read_descriptor()["instance"],old["instance"])
        self.assertEqual(self.raw(old),[])
        self.assertEqual(self.calls,[])
        self.bridge.close();self.bridge._activation.thread.join(2.5)
        cb._path().write_bytes(b"stale");cb._path().chmod(0o600)
        with self.assertRaises(cb.BridgeError):other.start()
        self.assertEqual(cb._path().read_bytes(),b"stale")

    def test_stop_handler_error_still_revokes(self):
        self.bridge.start()
        def fail(*_args):raise RuntimeError()
        child=subprocess.Popen([sys.executable,str(Path(__file__).with_name("bridge_cli.py")),"stop"],
                               stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
        until=time.monotonic()+3
        while child.poll() is None and time.monotonic()<until:
            self.bridge.poll(fail);time.sleep(.005)
        out,err=child.communicate(timeout=1)
        self.assertNotEqual(child.returncode,0)
        self.assertFalse(self.bridge.active())
        self.assertFalse(cb._path().exists())

    def test_unsupported_cli_rejected(self):
        self.bridge.start()
        self.assertNotEqual(self.cli("exec","anything")[0],0)
        self.assertEqual(self.calls,[])

@unittest.skipUnless(os.name=="nt","Windows DPAPI only")
class DpapiTest(unittest.TestCase):
    def test_current_user_roundtrip(self):
        data=b"DotConnect synthetic test "+os.urandom(32)
        encrypted=cb._dpapi(data,True)
        self.assertNotEqual(data,encrypted)
        self.assertNotIn(data,encrypted)
        self.assertEqual(cb._dpapi(encrypted,False),data)

if __name__=="__main__":unittest.main()
