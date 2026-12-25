import unittest
import queue
import threading
from unittest.mock import patch
from viewer import Viewer
from network_discovery import (windows_networks,default_network,update_selection,route_only_ipv4)

class NetworkDiscoveryTest(unittest.TestCase):
    def test_physical_wifi_preferred_over_virtual_and_loopback(self):
        rows=windows_networks([
            {"InterfaceAlias":"vEthernet WSL","IPAddress":"172.20.1.1","HardwareInterface":False,"Status":"Up"},
            {"InterfaceAlias":"Wi-Fi","IPAddress":"192.168.1.236","HardwareInterface":True,"Status":"Up"},
            {"InterfaceAlias":"Loopback","IPAddress":"127.0.0.1"},
            {"InterfaceAlias":"Ethernet","IPAddress":"10.0.0.4","HardwareInterface":True,"Status":"Disconnected"},
        ])
        self.assertEqual(rows,[("Wi-Fi","192.168.1.236")])
        self.assertEqual(default_network(rows,"172.20.1.1"),rows[0])

    def test_wifi_ambiguous_until_route_disambiguates(self):
        rows=[("Wi-Fi","192.168.1.2"),("Wi-Fi 2","192.168.2.2"),("Ethernet","10.0.0.3")]
        self.assertIsNone(default_network(rows))
        self.assertEqual(default_network(rows,"192.168.2.2"),rows[1])
        self.assertIsNone(default_network(rows,"10.0.0.3"))

    def test_unknown_adapter_filter_and_json_single_object(self):
        self.assertEqual(windows_networks({"InterfaceAlias":"Wi-Fi","IPAddress":"192.168.1.2"}),[("Wi-Fi","192.168.1.2")])
        self.assertEqual(windows_networks([{"InterfaceAlias":"VPN tunnel","IPAddress":"10.0.0.1"}]),[])
        self.assertEqual(windows_networks([{"InterfaceAlias":"Wi-Fi","IPAddress":"8.8.8.8"}]),[])

    def test_route_provisional_then_physical_and_manual_preserved(self):
        route="10.0.0.2"
        rows,value,auto=update_selection("","",[],route,False)
        self.assertIn(route,value)
        self.assertIn("verificando",value)
        rows,value2,auto2=update_selection(value,auto,[("Wi-Fi","192.168.1.236")],route,True)
        self.assertEqual(value2,"Wi-Fi — 192.168.1.236")
        self.assertEqual(auto2,value2)
        _,manual,_=update_selection("192.168.9.9",auto,[("Wi-Fi","192.168.1.236")],route,True)
        self.assertEqual(manual,"192.168.9.9")
        _,empty,_=update_selection(value,auto,[("Wi-Fi","192.168.1.2"),("Wi-Fi 2","192.168.2.2")],route,True)
        self.assertEqual(empty,"")

    def test_viewer_discovery_is_async_and_route_arrives_first(self):
        class Widget:
            def config(self,**kw):pass
        obj=Viewer.__new__(Viewer)
        obj.discovering=False;obj.session=None;obj.network_button=Widget();obj.status=Widget()
        obj.discovery_queue=queue.Queue()
        entered=threading.Event();release=threading.Event()
        def slow_query():
            entered.set()
            if not release.wait(3):raise AssertionError("test timed out")
            return [("Wi-Fi","192.168.1.236")]
        with patch("viewer.route_only_ipv4",return_value="192.168.1.236"),patch("viewer.detect_networks",side_effect=slow_query):
            obj.refresh_networks()
            self.assertTrue(entered.wait(1))
            self.assertEqual(obj.discovery_queue.get(timeout=1),("route",[],"192.168.1.236"))
            self.assertTrue(obj.discovery_queue.empty())
            release.set()
            self.assertEqual(obj.discovery_queue.get(timeout=2),("done",[("Wi-Fi","192.168.1.236")],"192.168.1.236"))

    def test_background_result_does_not_change_live_session(self):
        obj=Viewer.__new__(Viewer)
        obj.session=object();obj.discovering=True;obj.pending_network=None
        # No widgets exist on this fake: a GUI write while connected fails the test.
        rows=[("Wi-Fi","192.168.1.236")]
        obj.apply_network_discovery("done",rows,"192.168.1.236")
        self.assertEqual(obj.pending_network,("done",rows,"192.168.1.236"))
        self.assertFalse(obj.discovering)

    def test_route_only_never_sends(self):
        calls=[]
        class Fake:
            def __enter__(self):return self
            def __exit__(self,*args):pass
            def connect(self,peer):calls.append(("connect",peer))
            def getsockname(self):calls.append(("getsockname",));return ("192.168.1.236",12345)
            def send(self,*args):raise AssertionError("unexpected send")
            def sendto(self,*args):raise AssertionError("unexpected sendto")
        self.assertEqual(route_only_ipv4(lambda *a:Fake()),"192.168.1.236")
        self.assertEqual(calls,[("connect",("192.0.2.1",9)),("getsockname",)])

if __name__=="__main__":unittest.main()
