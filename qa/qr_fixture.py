"""Emit only a synthetic QR matrix for JVM interoperability testing."""
import sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"companion"))
from viewer import qr_matrix,pairing_payload
for row in qr_matrix(pairing_payload("192.168.1.236","a"*64,"b"*64,int(sys.argv[1]) if len(sys.argv)>1 else 0)):
    print("".join("1" if bit else "0" for bit in row))
