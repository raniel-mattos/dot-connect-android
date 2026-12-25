"""Checks declarativos do protótipo (não substituem auditoria ou teste físico)."""
from pathlib import Path
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
n="{http://schemas.android.com/apk/res/android}"
manifest=ET.parse(root/"app/src/main/AndroidManifest.xml").getroot()
permissions={p.get(n+"name") for p in manifest.findall("uses-permission")}
assert permissions=={"android.permission.INTERNET","android.permission.FOREGROUND_SERVICE","android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION","android.permission.POST_NOTIFICATIONS","android.permission.CAMERA"}
assert manifest.get("package")=="br.com.dotconnect"
assert int(manifest.get(n+"versionCode"))>=4
app=manifest.find("application")
assert app.get(n+"allowBackup")=="false"
assert app.get(n+"usesCleartextTraffic")=="false"
services=app.findall("service")
assert len(services)==1 and services[0].get(n+"exported")=="false"
assert services[0].get(n+"foregroundServiceType")=="mediaProjection"
assert services[0].get(n+"stopWithTask")=="true"
assert not app.findall("receiver") and not app.findall("provider")
activities={a.get(n+"name"):a for a in app.findall("activity")}
assert set(activities)=={".MainActivity",".ScannerActivity"}
assert activities[".MainActivity"].get(n+"exported")=="true"
assert activities[".ScannerActivity"].get(n+"exported")=="false"
assert manifest.find("uses-feature").get(n+"required")=="false"
queries={x.get(n+"name") for x in manifest.find("queries").findall("package")}
assert {"com.google.android.gm","ch.protonmail.android","com.openai.chatgpt"} <= queries
assert manifest.find("uses-sdk").get(n+"targetSdkVersion")=="33"
print("PASS: manifesto, pacote, versão crescente, serviço privado e permissões explícitas")
