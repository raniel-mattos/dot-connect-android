import hashlib, os, subprocess, tempfile, threading, unittest, zipfile
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
from local_control import (LocalControl,ControlError,Device,private_endpoint,parse_devices,control_args,
    _verify_archive,ENGINE_FOLDER,WINDOW_TITLE,local_env,adb_host_query)

HEADER="List of devices attached\n"
GOOD="192.168.2.55:38123\tdevice product:X6852-OP model:Infinix_X6852 device:Infinix-X6852 transport_id:3\n"
SECOND="10.0.0.4:34011\tdevice product:X6852-OP model:Infinix_X6852 device:Infinix-X6852 transport_id:8\n"
DEV=Device("192.168.2.55:38123","Infinix_X6852")
HELP=" ".join(("--serial","--window-title","--video-codec","--max-size","--max-fps","--video-bit-rate","--no-audio","--no-clipboard-autosync","--keyboard","--mouse","--gamepad","--no-power-on"))

class FakeProcess:
    def __init__(self,stubborn=False):self.rc=None;self.terminated=0;self.killed=0;self.stubborn=stubborn
    def poll(self):return self.rc
    def terminate(self):self.terminated+=1
    def kill(self):self.killed+=1;self.rc=-9
    def wait(self,timeout):
        if self.stubborn and not self.killed:raise subprocess.TimeoutExpired("owned",timeout)
        self.rc=0;return self.rc

class FakeCommands:
    def __init__(self):self.calls=[];self.launches=[];self.devices=HEADER+GOOD;self.tasklist="";self.version="scrcpy 5.2 <official>\n";self.help=HELP;self.proc=FakeProcess();self.before_list=None;self.host_calls=[];self.server=b"0029";self.fail_host=False
    def run(self,args,**kwargs):
        self.calls.append((args,kwargs));name=Path(args[0]).name
        if name=="scrcpy.exe" and args[1]=="--version":out=self.version
        elif name=="scrcpy.exe" and args[1]=="--help":out=self.help
        elif name=="adb.exe" and args[1]=="version":out="Android Debug Bridge version 1.0.41"
        elif name=="tasklist.exe":out=self.tasklist
        else:raise AssertionError(args)
        return SimpleNamespace(returncode=0,stdout=out)
    def popen(self,args,**kwargs):self.launches.append((args,kwargs));return self.proc
    def host_query(self,kind):
        self.host_calls.append(kind)
        if self.fail_host:raise ControlError("Servidor local ausente.")
        if kind=="version":return self.server
        if kind=="devices":
            if self.before_list:self.before_list()
            return self.devices.removeprefix(HEADER).encode()
        raise AssertionError(kind)
    def engine(self,home):return home/ENGINE_FOLDER
    def control(self):return LocalControl(Path("/fake"),run=self.run,popen=self.popen,verify=self.engine,platform="win32",host_query=self.host_query)

class LocalControlTests(unittest.TestCase):
    def test_private_endpoint(self):
        for s in ("10.1.2.3:12345","172.16.1.2:1024","192.168.1.5:65535"):self.assertTrue(private_endpoint(s))
        for s in ("8.8.8.8:12345","127.0.0.1:5037","169.254.1.2:12345","172.32.0.1:5556","192.168.1.2:5555","192.168.1.2:65536","192.168.01.2:12345","192.168.1.2:22","example.org:12345","adb-name._adb-tls-connect._tcp","192.168.1.2:12345;calc","::1:1234",None):self.assertFalse(private_endpoint(s))
    def test_parse_authorized_exact_model(self):
        data=HEADER+GOOD+"adb-alias._adb-tls-connect._tcp device model:Infinix_X6852\n"+"USB123 device model:Infinix_X6852\n"+"8.8.8.8:33333 device model:Infinix_X6852\n"+"192.168.2.90:33333 unauthorized model:Infinix_X6852\n"+"192.168.2.91:33333 device model:Different\n"
        self.assertEqual(parse_devices(data),(DEV,));self.assertEqual(len(parse_devices(data+SECOND)),2)
        self.assertEqual(parse_devices(HEADER+GOOD+"192.168.2.55:38123 offline\n"),())
        self.assertEqual(parse_devices(HEADER+GOOD+GOOD),(DEV,))
        with self.assertRaises(ControlError):parse_devices("arbitrary output")
    def test_no_auto_start_no_confirm_and_validation(self):
        f=FakeCommands();c=f.control();self.assertEqual(f.calls,[]);self.assertFalse(c.active())
        for args in ((DEV,960,20,False),(DEV,960,20,1),(DEV,720,99,True),(DEV,"960",20,True),(Device("8.8.8.8:12345",DEV.model),960,20,True),(Device(DEV.serial,"bad"),960,20,True)):
            with self.assertRaises(ControlError):c.start(*args)
        self.assertEqual(f.calls,[]);self.assertEqual(f.launches,[])
    def test_explicit_selection_and_exact_argv(self):
        f=FakeCommands();c=f.control();f.devices=HEADER+GOOD+SECOND
        self.assertEqual(len(c.discover()),2);self.assertEqual(f.launches,[])
        c.start(DEV,960,20,True);self.assertTrue(c.active());self.assertEqual(len(f.launches),1)
        argv,kw=f.launches[0]
        self.assertEqual(argv,["/fake/"+ENGINE_FOLDER+"/scrcpy.exe","--serial="+DEV.serial,"--window-title="+WINDOW_TITLE,"--video-codec=h264","--max-size=960","--max-fps=20","--video-bit-rate=2500000","--no-audio","--no-clipboard-autosync","--keyboard=disabled","--mouse=sdk","--gamepad=disabled","--no-power-on"])
        self.assertIs(kw["shell"],False);self.assertEqual(kw["env"]["ADB_SERVER_SOCKET"],"tcp:127.0.0.1:5037");self.assertEqual(kw["env"]["ADB_MDNS_AUTO_CONNECT"],"0")
        for args,kwargs in f.calls:
            self.assertIs(kwargs["shell"],False);self.assertNotIn("devices",args);self.assertNotIn("start-server",args);self.assertNotIn("kill-server",args)
        self.assertEqual(f.host_calls,["version","devices","version","devices","version","devices"])
        with self.assertRaises(ControlError):c.start(DEV,720,15,True)
        self.assertTrue(c.stop());self.assertEqual(f.proc.terminated,1);self.assertFalse(c.active())
    def test_optional_keyboard_explicit_and_server_absence(self):
        f=FakeCommands();c=f.control();f.fail_host=True
        with self.assertRaises(ControlError):c.discover()
        with self.assertRaises(ControlError):c.start(DEV,960,20,True,True)
        self.assertFalse(f.launches);f.fail_host=False;f.server=b"0028"
        with self.assertRaises(ControlError):c.start(DEV,960,20,True,True)
        self.assertFalse(f.launches);f.server=b"0029"
        with self.assertRaises(ControlError):c.start(DEV,960,20,True,"yes")
        c.start(DEV,960,20,True,True);self.assertIn("--keyboard=sdk",f.launches[0][0]);self.assertNotIn("--keyboard=disabled",f.launches[0][0]);c.stop()
    def test_fixed_local_adb_services_protocol(self):
        class FakeSocket:
            def __init__(self,data):self.data=data;self.sent=b""
            def __enter__(self):return self
            def __exit__(self,*_args):pass
            def settimeout(self,_value):pass
            def sendall(self,d):self.sent+=d
            def recv(self,n):d=self.data[:min(2,n)];self.data=self.data[len(d):];return d
        f=FakeSocket(b"OKAY00040029")
        with patch("local_control.socket.create_connection",return_value=f) as conn:
            self.assertEqual(adb_host_query("version"),b"0029");conn.assert_called_once_with(("127.0.0.1",5037),timeout=1.5);self.assertEqual(f.sent,b"000chost:version")
        f=FakeSocket(b"OKAY0000")
        with patch("local_control.socket.create_connection",return_value=f):self.assertEqual(adb_host_query("devices"),b"");self.assertEqual(f.sent,b"000ehost:devices-l")
        with patch("local_control.socket.create_connection",side_effect=OSError):
            with self.assertRaises(ControlError):adb_host_query("version")
        with patch("local_control.socket.create_connection",return_value=FakeSocket(b"FAIL0000")):
            with self.assertRaises(ControlError):adb_host_query("devices")
        with patch("local_control.socket.create_connection") as conn:
            with self.assertRaises(ControlError):adb_host_query("shell")
            conn.assert_not_called()
    def test_fail_stale_other_process_wrong_engine(self):
        f=FakeCommands();c=f.control();f.devices=HEADER+SECOND
        with self.assertRaises(ControlError):c.start(DEV,720,15,True)
        self.assertFalse(f.launches);f.devices=HEADER+GOOD;f.tasklist='"scrcpy.exe","124","Console","1","1 K"\n'
        with self.assertRaises(ControlError):c.start(DEV,720,15,True)
        f.tasklist="";f.version="scrcpy 5.1"
        with self.assertRaises(ControlError):c.start(DEV,720,15,True)
        f.version="scrcpy 5.2";f.help="--serial"
        with self.assertRaises(ControlError):c.start(DEV,720,15,True)
        self.assertFalse(f.launches)
    def test_stop_cancels_before_or_during_launch(self):
        f=FakeCommands();c=f.control();self.assertTrue(c.stop())
        with self.assertRaises(ControlError):c.start(DEV,720,15,True)
        self.assertFalse(f.launches)
        f=FakeCommands();c=f.control();arrived=threading.Event();release=threading.Event();failed=[]
        def wait_list():arrived.set();release.wait(2)
        f.before_list=wait_list
        def do_start():
            try:c.start(DEV,1080,20,True)
            except ControlError:failed.append(True)
        t=threading.Thread(target=do_start);t.start();self.assertTrue(arrived.wait(1));self.assertTrue(c.stop());release.set();t.join(2)
        self.assertEqual(failed,[True]);self.assertFalse(f.launches);self.assertFalse(c.active())
    def test_child_exit_and_bounded_owned_kill(self):
        f=FakeCommands();c=f.control();f.proc.stubborn=True;c.start(DEV,1080,20,True);self.assertTrue(c.stop());self.assertEqual((f.proc.terminated,f.proc.killed),(1,1));self.assertFalse(c.active())
        f=FakeCommands();c=f.control();c.start(DEV,720,15,True);f.proc.rc=2;self.assertEqual(c.poll(),2);self.assertFalse(c.active());self.assertTrue(c.stop());self.assertEqual(f.proc.terminated,0)
    def test_sanitized_environment(self):
        with patch.dict(os.environ,{"ADB_SERVER_SOCKET":"tcp:remote:5037","ANDROID_SERIAL":"bad","ADB_VENDOR_KEYS":"bad","SCRCPY_SERVER_PATH":"bad","PATH":"bad"}):
            e=local_env(Path("/fake"));self.assertEqual(e["ADB_SERVER_SOCKET"],"tcp:127.0.0.1:5037");self.assertNotIn("ANDROID_SERIAL",e);self.assertNotIn("ADB_VENDOR_KEYS",e);self.assertNotEqual(e["SCRCPY_SERVER_PATH"],"bad");self.assertNotIn("bad",e["PATH"])
    def test_archive_runtime_integrity(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);zipname=root/"official.zip";engine=root/ENGINE_FOLDER;engine.mkdir()
            data={"scrcpy.exe":b"synthetic", "adb.exe":b"synthetic2","scrcpy-server":b"server","lib.dll":b"dll"}
            with zipfile.ZipFile(zipname,"w") as z:
                for name,value in data.items():z.writestr(ENGINE_FOLDER+"/"+name,value);(engine/name).write_bytes(value)
            digest=hashlib.sha256(zipname.read_bytes()).hexdigest()
            self.assertEqual(_verify_archive(zipname,engine,digest),engine.resolve())
            with self.assertRaises(ControlError):_verify_archive(zipname,engine,"f"*64)
            (engine/"lib.dll").write_bytes(b"changed")
            with self.assertRaises(ControlError):_verify_archive(zipname,engine,digest)
            (engine/"lib.dll").write_bytes(data["lib.dll"]);(engine/"extra.dll").write_bytes(b"extra")
            with self.assertRaises(ControlError):_verify_archive(zipname,engine,digest)

if __name__=="__main__":unittest.main()
