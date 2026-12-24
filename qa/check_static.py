#!/usr/bin/env python3
"""Read-only QA checks, no install/device/account access."""
from pathlib import Path
import hashlib, sys, xml.etree.ElementTree as ET, zipfile
root = Path(__file__).resolve().parents[1]
ns = '{http://schemas.android.com/apk/res/android}'
manifest = root / 'app/src/main/AndroidManifest.xml'
tree=ET.parse(manifest).getroot()
permissions={p.get(ns+'name') for p in tree.findall('uses-permission')}
allowed={'android.permission.FOREGROUND_SERVICE','android.permission.POST_NOTIFICATIONS','android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION'}
failures=[]
def check(flag,label):
    print(('PASS ' if flag else 'FAIL ')+label)
    if not flag: failures.append(label)
check(permissions <= allowed, 'permissões limitadas: '+str(sorted(permissions)))
check('android.permission.INTERNET' not in permissions, 'MVP local sem INTERNET')
app=tree.find('application')
check(app.get(ns+'allowBackup')=='false','backup desabilitado')
check(app.get(ns+'usesCleartextTraffic')=='false','cleartext explicitamente desabilitado')
svcs=app.findall('service')
check(len(svcs)==1 and svcs[0].get(ns+'exported')=='false' and svcs[0].get(ns+'foregroundServiceType')=='mediaProjection','único serviço, privado, mediaProjection')
check(not app.findall('receiver') and not app.findall('provider'), 'sem receivers/providers estáticos')
check(len(app.findall('activity'))==1 and app.findall('activity')[0].get(ns+'exported')=='true', 'uma Activity launcher exportada')
target=int(tree.find('uses-sdk').get(ns+'targetSdkVersion'))
print(f'INFO targetSdk={target}; assinatura de teste e compatibilidade física separadas')
if target>=34: check('android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION' in permissions,'permissão de serviço API 34+')
apk=root/'build/dot-connect.apk'
if apk.exists():
    data=apk.read_bytes()
    print('SHA256', hashlib.sha256(data).hexdigest(), 'SIZE',len(data))
    with zipfile.ZipFile(apk) as z:
        names=set(z.namelist())
        check(z.testzip() is None,'CRC/integridade ZIP')
        check({'classes.dex','AndroidManifest.xml'}.issubset(names),'manifesto binário e DEX presentes')
        check(not any(n.endswith(('.jks','.keystore','.pem','.key')) for n in names),'sem chave privada incorporada por nome')
    print('PENDENTE: manifesto APK binário e assinatura criptográfica com stock SDK/aapt/apksigner')
else: print('BLOQUEADO: APK ainda não disponível')
sys.exit(bool(failures))
