import threading
import sys
import time
import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch
from control_flow import LocalFlow
import viewer


class FakeRunner:
    def __init__(self):
        self.device=SimpleNamespace(label="Meu telefone — 192.168.1.2:12345",serial="192.168.1.2:12345",model="Teste")
        self.calls=[]
        self.enter=threading.Event();self.release=threading.Event()
        self.child=False
        self.fail_stop=False
        self.exit_code=None
    def discover(self):
        self.calls.append("discover")
        return (self.device,)
    def start(self,device,size,fps,confirmed,keyboard=False):
        self.calls.append(("start",device,size,fps,confirmed,keyboard))
        self.enter.set()
        self.release.wait(1)
        self.child=True
    def poll(self):
        return self.exit_code
    def active(self):return self.child
    def stop(self):
        self.calls.append("stop")
        if self.fail_stop:return False
        self.child=False
        return True


def until(flow,state):
    deadline=time.monotonic()+2
    while flow.state!=state and time.monotonic()<deadline:
        flow.tick();time.sleep(.005)
    flow.tick()
    if flow.state!=state:raise AssertionError((flow.state,state))


class ControlFlowTest(unittest.TestCase):
    def test_explicit_discovery_selection_and_confirmation(self):
        flow=LocalFlow();runner=FakeRunner();factory=Mock(return_value=runner)
        self.assertFalse(flow.start(runner.device,960,20,True));factory.assert_not_called()
        self.assertTrue(flow.discover(factory));until(flow,"choose")
        self.assertFalse(flow.discover(factory));factory.assert_called_once()
        self.assertFalse(flow.start(runner.device,960,20,False))
        self.assertFalse(flow.start(runner.device,960,20,1))
        self.assertFalse(flow.start(runner.device,960.0,20,True))
        self.assertFalse(flow.start(object(),960,20,True))
        self.assertFalse(flow.start(runner.device,999,20,True))
        self.assertEqual(runner.calls,["discover"])
        runner.release.set()
        self.assertTrue(flow.start(runner.device,960,20,True));until(flow,"active")
        self.assertEqual(runner.calls[-1],("start",runner.device,960,20,True,False))
        self.assertFalse(flow.discover(factory))
        runner.exit_code=0;until(flow,"idle")
        self.assertFalse(runner.child)

    def test_cancel_while_start_pending_owns_late_child(self):
        flow=LocalFlow();runner=FakeRunner()
        flow.discover(lambda:runner);until(flow,"choose")
        flow.start(runner.device,720,15,True)
        self.assertTrue(runner.enter.wait(1))
        flow.stop()
        # Stop worker can complete before the pending start returns.
        deadline=time.monotonic()+1
        while flow.stop_pending and time.monotonic()<deadline:
            flow.tick();time.sleep(.005)
        self.assertEqual(flow.state,"stopping")
        runner.release.set();until(flow,"idle")
        self.assertFalse(runner.child)
        self.assertGreaterEqual(runner.calls.count("stop"),2)

    def test_stop_failure_retains_exclusivity(self):
        flow=LocalFlow();runner=FakeRunner()
        flow.discover(lambda:runner);until(flow,"choose")
        runner.release.set();flow.start(runner.device,960,20,True);until(flow,"active")
        runner.fail_stop=True;flow.stop();until(flow,"stop_failed")
        self.assertTrue(runner.child)
        self.assertFalse(flow.discover(lambda:runner))
        runner.fail_stop=False;flow.stop();until(flow,"idle")
        self.assertFalse(runner.child)

    def test_viewer_explicit_dialog_and_selected_device_only(self):
        messagebox=SimpleNamespace(askyesno=Mock())
        v=viewer.Viewer.__new__(viewer.Viewer)
        v.root=Mock();v.session=None;v.closing=False
        v.control=Mock(state="choose")
        edge=FakeRunner().device
        v.control.devices=(edge,)
        v.control_device=Mock();v.control_resolution=Mock();v.control_fps=Mock()
        v.control_launch=Mock();v.status=Mock();v.control_keyboard=Mock();v.control_keyboard_box=Mock()
        v.control_keyboard.get.return_value=False
        v.control_resolution.get.return_value="960";v.control_fps.get.return_value="20"
        v.control_device.current.return_value=-1
        with patch.dict(sys.modules,{"tkinter":SimpleNamespace(messagebox=messagebox)}):
            with patch.object(messagebox,"askyesno",return_value=True) as dialog:
                v.launch_control();dialog.assert_not_called()
                v.control.start.assert_not_called()
            v.control_device.current.return_value=0
            with patch.object(messagebox,"askyesno",return_value=False) as dialog:
                v.launch_control()
                self.assertEqual(dialog.call_args.kwargs["default"],"no")
                self.assertIn("ponteiro",dialog.call_args.args[1])
                v.control.start.assert_not_called()
            with patch.object(messagebox,"askyesno",return_value=True):
                v.launch_control()
                v.control.start.assert_called_once_with(edge,960,20,True,False)
            v.control.start.reset_mock();v.control_keyboard.get.return_value=True
            with patch.object(messagebox,"askyesno",return_value=True) as dialog:
                v.launch_control();v.control.start.assert_called_once_with(edge,960,20,True,True)
                self.assertIn("ativado para entrada manual",dialog.call_args.args[1])

    def test_viewer_exclusion_and_close_wait(self):
        v=viewer.Viewer.__new__(viewer.Viewer)
        v.root=Mock()
        v.session=None
        v.control=Mock(state="starting")
        v.control_launch=Mock();v.status=Mock()
        v.closing=False
        with patch.object(viewer,"Session") as remote:
            v.start()
            remote.assert_not_called()
        v.close()
        self.assertTrue(v.closing)
        v.control.stop.assert_called_once()
        v.root.destroy.assert_not_called()
        v.session=object()
        v.control.state="idle"
        v.closing=False
        v.open_control()
        v.control.discover.assert_not_called()


if __name__=="__main__":unittest.main()
