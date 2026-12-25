"""Local-only IPv4 discovery. No packets are sent, no session is started."""
import ipaddress
import json
import os
import re
import shutil
import socket
import subprocess

NETWORKS=tuple(ipaddress.ip_network(x) for x in ("10.0.0.0/8","172.16.0.0/12","192.168.0.0/16"))
WINDOWS_TIMEOUT=25
WIFI=re.compile(r"(?i)wi[ -]?fi|wireless|wlan|^wl")
VIRTUAL=re.compile(r"(?i)virtual|vethernet|hyper-v|vmware|virtualbox|docker|wsl|vpn|tailscale|wireguard|loopback|zero.?tier|hamachi|\btap\b|\btun\b")

WINDOWS_QUERY=r"""
$ErrorActionPreference='Stop'; $ProgressPreference='SilentlyContinue'
[Console]::OutputEncoding=[System.Text.UTF8Encoding]::new($false)
$addr=@(Get-NetIPAddress -AddressFamily IPv4 | Where-Object {$_.AddressState -eq 'Preferred' -and -not $_.SkipAsSource})
$adapters=@{}; try { Get-NetAdapter -IncludeHidden -ErrorAction Stop | ForEach-Object {$adapters[[int]$_.InterfaceIndex]=$_} } catch {}
$rows=@($addr | ForEach-Object {
  $a=$adapters[[int]$_.InterfaceIndex]
  [pscustomobject]@{InterfaceAlias=$_.InterfaceAlias;IPAddress=$_.IPAddress;InterfaceIndex=$_.InterfaceIndex;HardwareInterface=if($null -ne $a){[bool]$a.HardwareInterface}else{$null};Status=if($null -ne $a){[string]$a.Status}else{$null};InterfaceDescription=if($null -ne $a){[string]$a.InterfaceDescription}else{''};InterfaceType=if($null -ne $a){[int]$a.ifType}else{0}}
})
ConvertTo-Json -InputObject $rows -Compress -Depth 3
"""

def private_ip(value):
    if not isinstance(value,str):return False
    try:
        ip=ipaddress.IPv4Address(value)
        return any(ip in network for network in NETWORKS)
    except ValueError:return False

def normalize_networks(rows):
    seen=set();out=[]
    for label,ip in rows:
        if private_ip(ip) and ip not in seen:
            seen.add(ip);out.append((str(label),ip))
    return out

def windows_networks(records):
    """Prefer known physical Up adapters; unknown origins only if physical discovery unavailable."""
    if isinstance(records,dict):records=[records]
    if not isinstance(records,list):return []
    physical=[];unknown=[]
    for item in records:
        if not isinstance(item,dict):continue
        ip=item.get("IPAddress")
        if not private_ip(ip):continue
        alias=str(item.get("InterfaceAlias") or "Rede")
        description=str(item.get("InterfaceDescription") or "")
        hardware=item.get("HardwareInterface")
        status=item.get("Status")
        if hardware is False or VIRTUAL.search(alias+" "+description):continue
        if status and str(status).lower()!="up":continue
        label=" ".join(alias.split())[:60] or "Rede"
        if not WIFI.search(label) and (WIFI.search(description) or item.get("InterfaceType")==71):label="Wi-Fi • "+label
        (physical if hardware is True else unknown).append((label,ip))
    return normalize_networks(physical if physical else unknown)

def default_network(rows,route=None):
    wifi=[row for row in rows if WIFI.search(row[0])]
    if len(wifi)==1:return wifi[0]
    candidates=wifi if wifi else rows
    if len(candidates)==1:return candidates[0]
    matches=[row for row in candidates if row[1]==route]
    return matches[0] if len(matches)==1 else None

def route_only_ipv4(socket_factory=socket.socket):
    """Local OS routing lookup via UDP connect; never calls send/sendto or receives data."""
    try:
        with socket_factory(socket.AF_INET,socket.SOCK_DGRAM) as route:
            route.connect(("192.0.2.1",9)) # RFC 5737 documentation address, no datagram sent.
            address=route.getsockname()[0]
            return address if private_ip(address) else None
    except (OSError,ValueError):return None

def detect_networks():
    try:
        if os.name=="nt":
            result=subprocess.run(["powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-Command",WINDOWS_QUERY],
                capture_output=True,timeout=WINDOWS_TIMEOUT,check=True,creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
            raw=result.stdout.decode("utf-8-sig").strip()
            return windows_networks(json.loads(raw)) if raw else []
        if shutil.which("ip"):
            raw=subprocess.run(["ip","-j","-4","address","show","up"],capture_output=True,text=True,timeout=5,check=True).stdout
            rows=[]
            for interface in json.loads(raw):
                name=interface.get("ifname","Rede")
                if VIRTUAL.search(name):continue
                for addr in interface.get("addr_info",[]):rows.append((name,addr.get("local","")))
            return normalize_networks(rows)
    except (OSError,ValueError,TypeError,subprocess.SubprocessError):pass
    return []

def choice_label(row):return f"{row[0]} — {row[1]}"

def update_selection(current,previous_auto,rows,route,final):
    """Pure selection policy: preserve manual entry; route provisional, physical final."""
    rows=list(rows)
    if not rows and route:
        rows=[("Rota local (não confirmada)" if final else "Rota local (verificando)",route)]
    default=default_network(rows,route)
    # A user-edited address/choice is never overwritten by background discovery.
    automatic=current==previous_auto or not current
    next_value=choice_label(default) if default else ""
    selected=next_value if automatic else current
    next_auto=next_value if automatic else previous_auto
    return rows,selected,next_auto
