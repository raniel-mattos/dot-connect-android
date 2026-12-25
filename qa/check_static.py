"""Checks declarativos do protótipo (não substituem auditoria ou teste físico)."""
from pathlib import Path
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
n="{http://schemas.android.com/apk/res/android}"
manifest=ET.parse(root/"app/src/main/AndroidManifest.xml").getroot()
permissions={p.get(n+"name") for p in manifest.findall("uses-permission")}
assert permissions=={"android.permission.INTERNET","android.permission.FOREGROUND_SERVICE","android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION","android.permission.POST_NOTIFICATIONS","android.permission.CAMERA"}
assert manifest.get("package")=="br.com.dotconnect"
assert int(manifest.get(n+"versionCode"))>=6
app=manifest.find("application")
assert app.get(n+"allowBackup")=="false"
assert app.get(n+"usesCleartextTraffic")=="false"
services=app.findall("service")
assert len(services)==1 and services[0].get(n+"exported")=="false"
assert services[0].get(n+"foregroundServiceType")=="mediaProjection"
assert services[0].get(n+"stopWithTask")=="true"
assert not app.findall("receiver") and not app.findall("provider")
activities={a.get(n+"name"):a for a in app.findall("activity")}
assert set(activities)=={".MainActivity",".ScannerActivity",".ManualDemoActivity"}
assert activities[".ManualDemoActivity"].get(n+"exported")=="false"
assert manifest.get(n+"versionName")=="0.4.5"
assert manifest.get(n+"versionCode")=="10"
assert activities[".MainActivity"].get(n+"exported")=="true"
assert activities[".ScannerActivity"].get(n+"exported")=="false"
assert manifest.find("uses-feature").get(n+"required")=="false"
queries={x.get(n+"name") for x in manifest.find("queries").findall("package")}
assert {"com.google.android.gm","ch.protonmail.android","com.openai.chatgpt"} <= queries
assert manifest.find("uses-sdk").get(n+"targetSdkVersion")=="33"
print("PASS: manifesto, pacote, versão crescente, serviço privado e permissões explícitas")

demo=(root/"app/src/main/java/br/com/dotconnect/ManualDemoActivity.java").read_text()
for forbidden in ("dispatchGesture","performGlobalAction","ACTION_SET_TEXT","getRootInActiveWindow","AccessibilityService","InputManager"):
    assert forbidden not in demo
assert "performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK" in demo
assert "FLAG_SECURE" in demo
print("PASS: demonstração privada, ações apenas em Views próprias, sem serviço de acessibilidade ou gestos globais")
