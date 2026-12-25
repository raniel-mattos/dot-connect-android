"""UI coordinator for a single explicitly requested local-control operation."""
import queue
import threading


class LocalFlow:
    def __init__(self):
        self.state="idle"
        self.runner=None
        self.devices=()
        self.events=queue.Queue()
        self.cancel=threading.Event()
        self.job_pending=False
        self.stop_pending=False
        self.stop_ok=False
        self.last_error=None

    def _worker(self, kind, action):
        def work():
            try:
                result=action()
                self.events.put((kind,True,result))
            except Exception as exc:
                # Only our fixed runner diagnostics; never arbitrary subprocess output or traces.
                from local_control import ControlError
                self.events.put((kind,False,str(exc) if isinstance(exc,ControlError) else None))
        t=threading.Thread(target=work,daemon=True)
        try:t.start()
        except RuntimeError:self.events.put((kind,False,None))

    def discover(self, factory):
        if self.state!="idle":return False
        self.runner=factory()
        self.devices=()
        self.last_error=None
        self.cancel.clear()
        self.state="discovering"
        self.job_pending=True
        self._worker("discover",self.runner.discover)
        return True

    def start(self,device,size,fps,confirmed,keyboard=False):
        if self.state!="choose" or confirmed is not True or device not in self.devices:return False
        if type(size) is not int or size not in (720,960,1080) or type(fps) is not int or fps not in (15,20) or type(keyboard) is not bool:return False
        self.state="starting"
        self.job_pending=True
        runner=self.runner
        def launch():
            if self.cancel.is_set():return None
            try:return runner.start(device,size,fps,confirmed=True,keyboard=keyboard)
            finally:
                # A cancellation can occur immediately before the runner's own start lock.
                # Clean up after the start call returns, even if the parallel stop ran earlier.
                if self.cancel.is_set():runner.stop()
        self._worker("start",launch)
        return True

    def stop(self):
        if self.state=="idle":return
        self.cancel.set()
        self.state="stopping"
        if self.stop_pending:return
        self.stop_pending=True
        self.stop_ok=False
        self._worker("stop",self.runner.stop)

    def tick(self):
        updates=[]
        while True:
            try:kind,ok,result=self.events.get_nowait()
            except queue.Empty:break
            if kind=="stop":
                self.stop_pending=False
                self.stop_ok=ok and result is True
                continue
            self.job_pending=False
            if not ok:self.last_error=result
            if self.state in ("stopping","stop_failed"):
                # A pending discover/start must have returned before releasing exclusivity.
                continue
            if kind=="discover":
                self.devices=tuple(result) if ok else ()
                self.state="choose"
                updates.append("devices" if ok else "discover_error")
            elif kind=="start":
                if ok:
                    self.state="active"
                    updates.append("active")
                else:
                    # Never assume a launch exception means no child was created.
                    self.stop()
                    updates.append("start_error")

        if self.state=="active":
            try:code=self.runner.poll()
            except Exception:
                self.stop()
                updates.append("start_error")
            else:
                if code is not None:
                    self.stop()
                    updates.append("child_ended")

        if self.state=="stopping" and not self.job_pending and not self.stop_pending:
            try:owned_active=self.runner.active()
            except Exception:owned_active=True
            if self.stop_ok and not owned_active:
                self.runner=None
                self.devices=()
                self.state="idle"
                updates.append("stopped")
            else:
                self.state="stop_failed"
                updates.append("stop_failed")
        return updates
