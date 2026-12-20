# SPDX-License-Identifier: GPL-3.0-or-later
"""Compile the network helper. No signing material is read by this script."""
import argparse, os, shutil, subprocess, tempfile
from pathlib import Path
from zipfile import ZipFile,ZipInfo

root = Path(__file__).resolve().parent
arg = argparse.ArgumentParser()
arg.add_argument('--out', type=Path, default=Path('rime-nas-helper-unsigned.apk'))
arg.add_argument('--tools', default='37.0.0')
args = arg.parse_args()
sdk = Path(os.environ['ANDROID_HOME'])
jdk = Path(os.environ['JAVA_HOME'])/'bin'
tools = sdk/'build-tools'/args.tools
android = sdk/'platforms/android-35/android.jar'
win = os.name == 'nt'
def run(*cmd):
    subprocess.run([str(x) for x in cmd], check=True)

with tempfile.TemporaryDirectory() as temp:
    tmp = Path(temp)
    classes = tmp/'classes'
    dex = tmp/'dex'
    classes.mkdir()
    dex.mkdir()
    run(jdk/('javac.exe' if win else 'javac'), '--release', '8', '-encoding', 'UTF-8',
        '-classpath', android, '-d', classes, *sorted(root.glob('*.java')))
    run(tools/('d8.bat' if win else 'd8'), '--lib', android, '--min-api', '29',
        '--output', dex, *sorted(classes.rglob('*.class')))
    raw = tmp/'unsigned.apk'
    run(tools/('aapt2.exe' if win else 'aapt2'), 'link', '--manifest',root/'AndroidManifest.xml',
        '-I',android,'-o',raw)
    with ZipFile(raw,'a') as z:
        z.writestr(ZipInfo('classes.dex',(2026,12,20,0,0,0)),(dex/'classes.dex').read_bytes())
    args.out.parent.mkdir(exist_ok=True,parents=True)
    run(tools/('zipalign.exe' if win else 'zipalign'), '-f','4',raw,args.out)
