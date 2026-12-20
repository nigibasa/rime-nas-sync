# SPDX-License-Identifier: GPL-3.0-or-later
"""Prepare the offline Trime build in a NEW directory, without an in-app network client."""
from pathlib import Path
from zipfile import ZipFile
import argparse
import hashlib
import shutil
import urllib.request

HERE = Path(__file__).resolve().parent
BASE = 'https://github.com/nigibasa/trime-merge-alerts/releases/download/v1.0.1/trime-merge-alerts-v1.0.1-source.zip'
HASH = '21faae89f102c877780a6a9445cadc8216ba754a6be61c919fdd73469b197f76'
SCHEMA = '9a84d2e3b7dde7c9fc68c1a5b9e96702167484a3d7f946dfdde6466b42b6cb48'
parser = argparse.ArgumentParser()
parser.add_argument('--base', type=Path, default=Path('trime-merge-alerts-v1.0.1-source.zip'))
parser.add_argument('--preset', type=Path, default=Path('rime-nas-schema-android.zip'))
parser.add_argument('--out', type=Path, default=Path('trime-nas'))
args = parser.parse_args()
if not args.base.exists():
    with urllib.request.urlopen(BASE, timeout=120) as r:
        args.base.write_bytes(r.read())
for f, want in ((args.base, HASH), (args.preset, SCHEMA)):
    if hashlib.sha256(f.read_bytes()).hexdigest() != want:
        raise SystemExit(f"Unexpected hash: {f.name}")
dest = args.out
dest.mkdir(parents=True,exist_ok=False)
prefix = 'trime-merge-alerts-v1.0.1/trime/'
with ZipFile(args.base) as z:
    for member in z.namelist():
        if not member.startswith(prefix) or member.endswith('/'):
            continue
        p = dest / member[len(prefix):]
        p.parent.mkdir(parents=True,exist_ok=True)
        p.write_bytes(z.read(member))
(dest / 'gradlew').chmod(0o755)
app = dest/'app'
main = app/'src/main'
src = main/'java/com/osfans/trime'
shutil.copyfile(HERE/'Preset.kt',src/'core/data/Preset.kt')
shutil.copyfile(HERE/'MergeRequest.kt',src/'worker/MergeRequest.kt')
shutil.copyfile(args.preset,main/'assets/preset.zip')

def edit(path, pairs):
    s = path.read_text(encoding='utf-8')
    for old, new in pairs:
        if old not in s:
            raise ValueError(f"Base revision mismatch: {path.name}")
        s = s.replace(old,new)
    note = 'Modified for Rime NAS Sync 1.0.0 on 2026-12-20.'
    if path.suffix == '.xml':
        comment = '<!-- '+note+' -->\n'
        if s.startswith('<?xml'):
            s = s.replace('\n','\n'+comment,1)
        else:
            s = comment+s
    else:
        s = '// '+note+'\n'+s
    path.write_bytes(s.encode())

edit(app/'build.gradle.kts',[
    ('com.osfans.trime.mergealerts','com.osfans.trime.naslite'),
    ('nigibasa/trime-merge-alerts','nigibasa/rime-nas-sync'),
    ('Trime Merge Alerts','Rime NAS Sync'),('v1.0.1','v1.0.0'),
    ('3.3.13-alerts.1','3.3.13-nas.1'),('20261201','20261220')])
edit(src/'core/Rime.kt',[('        DataManager.sync()\n','        DataManager.sync()\n        com.osfans.trime.core.data.Preset.install()\n')])
edit(src/'data/prefs/AppPrefs.kt',[
    ('DATA_STORAGE_MODE, DataStorageMode.EXTERNAL_SYNC','DATA_STORAGE_MODE, DataStorageMode.APP_STORAGE'),
    ('bool(PERIODIC_BACKGROUND_SYNC, false)','bool(PERIODIC_BACKGROUND_SYNC, true)')])
edit(main/'AndroidManifest.xml',[
    ('android:allowBackup="true"','android:allowBackup="false"'),
    ('    <application\n','''    <permission android:name="com.osfans.trime.naslite.permission.REQUEST_MERGE"
        android:protectionLevel="signature" />
    <application
'''),
    ('    </application>','''        <receiver android:name="com.osfans.trime.worker.MergeRequest"
            android:exported="true"
            android:permission="com.osfans.trime.naslite.permission.REQUEST_MERGE"/>
    </application>''')])
for locale,old,label in [('values','Trime Merge Alerts','Trime Wanxiang Lite'),
                         ('values-zh-rCN','同文·合并提醒版','同文·万象九键'),
                         ('values-zh-rTW','同文·合併提醒版','同文·萬象九鍵')]:
    edit(main/f'res/{locale}/alerts_app_label.xml',[(old,label)])
print('Offline keyboard sources prepared')
