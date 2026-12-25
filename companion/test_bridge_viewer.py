"""No real phone or ADB: test the exact Viewer dispatch and consent gates."""
import sys
import os
import json
import subprocess
import tempfile
import time
from pathlib import Path
import threading
import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch
import viewer
from command_bridge import Bridge, BridgeError


def fake_viewer():
    v=viewer.Viewer.__new__(viewer.Viewer)
    v.closing=False
    v.active_view=True
    v.fullscreen=False
    v.session=SimpleNamespace(stop_event=threading.Event(),expired=lambda:False)
    v.control=SimpleNamespace(state="idle",runner=None)
    v.bridge=Mock()
    v.bridge.active.return_value=True
    v.bridge_target=v.session
    v.bridge_button=Mock()
    v.bridge.remaining.return_value=600
    v.root=Mock()
    v.stop=Mock()
    def toggle():
        v.fullscreen=not v.fullscreen
    v.toggle_fullscreen=toggle
    return v


class ViewerBridgeTest(unittest.TestCase):
    def test_exact_session_action(self):
        v=fake_viewer()
        self.assertEqual(v.bridge_command("status",None),{"state":"viewing","fullscreen":False})
        self.assertEqual(v.bridge_command("fullscreen","on"),{"fullscreen":True})
        self.assertEqual(v.bridge_command("fullscreen","on"),{"fullscreen":True})
        self.assertEqual(v.bridge_command("fullscreen","off"),{"fullscreen":False})
        self.assertEqual(v.bridge_command("stop",None),{"stop_requested":True})
        v.stop.assert_called_once_with(revoke_bridge=False)
        with self.assertRaises(BridgeError):v.bridge_command("fullscreen","on")

    def test_stale_pairing_and_revoked_denied(self):
        for reason in ("expiry","old","closing","pairing","bridge","dead"):
            v=fake_viewer()
            if reason=="expiry":v.session.expired=lambda:True
            if reason=="old":v.bridge_target=object()
            if reason=="closing":v.closing=True
            if reason=="pairing":v.active_view=False
            if reason=="bridge":v.bridge.active.return_value=False
            if reason=="dead":v.session.stop_event.set()
            with self.subTest(reason=reason),self.assertRaises(BridgeError):v.bridge_command("status",None)

    def test_control_only_status_stop(self):
        v=fake_viewer()
        v.session=None
        runner=object()
        v.bridge_target=runner
        v.control=SimpleNamespace(state="active",runner=runner)
        self.assertEqual(v.bridge_command("status",None),{"state":"control","fullscreen":False})
        for command,value in (("fullscreen","on"),("start",None),("tap",(1,1)),("shell","x")):
            with self.assertRaises(BridgeError):v.bridge_command(command,value)
        self.assertEqual(v.bridge_command("stop",None),{"stop_requested":True})

    def test_bridge_expires_does_not_close_video(self):
        v=fake_viewer()
        v.bridge.active.return_value=False
        v.refresh_bridge()
        v.bridge.close.assert_called_once()
        self.assertIsNone(v.bridge_target)
        v.stop.assert_not_called()
        self.assertFalse(v.session.stop_event.is_set())

    def test_local_opt_in_and_recheck_after_dialog(self):
        v=fake_viewer()
        v.bridge.active.return_value=False
        v.bridge_target=None
        mb=Mock()
        fake=SimpleNamespace(messagebox=mb)
        # Running CI does not require Tk/X server.
        with patch.dict(sys.modules,{"tkinter":fake}):
            mb.askyesno.return_value=False
            v.toggle_bridge()
            v.bridge.start.assert_not_called()
            def approve_stale(*a,**kw):
                v.session.stop_event.set()
                return True
            mb.askyesno.side_effect=approve_stale
            v.toggle_bridge()
            v.bridge.start.assert_not_called()
            v.session.stop_event.clear()
            mb.askyesno.side_effect=None
            mb.askyesno.return_value=True
            v.toggle_bridge()
            v.bridge.start.assert_called_once()


    def test_real_cli_to_exact_viewer_dispatch(self):
        v=fake_viewer()
        v.bridge=Bridge()
        v.toggle_fullscreen=viewer.Viewer.toggle_fullscreen.__get__(v)
        v.full_button=Mock()
        def call(*args):
            child=subprocess.Popen([sys.executable,str(Path(__file__).with_name("bridge_cli.py")),*args],
                stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
            try:
                end=time.monotonic()+4
                while child.poll() is None and time.monotonic()<end:
                    v.refresh_bridge()
                    time.sleep(.005)
                out,err=child.communicate(timeout=.2)
                return child.returncode,out,err
            finally:
                if child.poll() is None:child.kill();child.communicate()
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ,{"LOCALAPPDATA" if os.name=="nt" else "DOT_CONNECT_BRIDGE_TEST_DIR":tmp}):
            try:
                v.bridge_target=None
                self.assertNotEqual(call("status")[0],0)
                v.bridge.start()
                v.bridge_target=v.session
                self.assertEqual(json.loads(call("status")[1]),{"state":"viewing","fullscreen":False})
                self.assertEqual(json.loads(call("fullscreen","on")[1]),{"fullscreen":True})
                v.root.attributes.assert_called_with("-fullscreen",True)
                self.assertEqual(json.loads(call("fullscreen","off")[1]),{"fullscreen":False})
                v.root.attributes.assert_called_with("-fullscreen",False)
                self.assertEqual(json.loads(call("stop")[1]),{"stop_requested":True})
                v.stop.assert_called_once_with(revoke_bridge=False)
                self.assertFalse(v.bridge.active())
                self.assertNotEqual(call("status")[0],0)
            finally:
                v.bridge.close()
                if v.bridge._activation is not None:v.bridge._activation.thread.join(2.5)
