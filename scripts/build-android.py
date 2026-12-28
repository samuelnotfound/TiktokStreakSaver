"""Build a small native Android APK with Kotlin, Material 3 and the Rust sender."""
import argparse
import os
import platform
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
src = ROOT / 'src/android'
sdk = Path(os.environ['ANDROID_HOME'])
ndk = Path(os.environ['ANDROID_NDK_HOME'])
win = os.name == 'nt'
bt = sdk / 'build-tools/35.0.0'
gradle = shutil.which('gradle.bat' if win else 'gradle')
host = {'Darwin': 'darwin', 'Windows': 'windows', 'Linux': 'linux'}[platform.system()]
llvm = ndk / 'toolchains/llvm/prebuilt' / (host + '-x86_64') / 'bin'
abis = {'arm64-v8a': ('android-arm64', 'aarch64'), 'x86_64': ('android-x64', 'x86_64')}

def run(*args):
    subprocess.run(list(map(str, args)), check=True)

def build(out, fast, preview):
    if not gradle:
        raise SystemExit("Add Gradle 8.11.1 to PATH before building.")
    if not fast:
        run(sys.executable, ROOT / 'scripts/build-messaging.py', 'android', '--rids', ';'.join(v[0] for v in abis.values()))
    out.mkdir(exist_ok=True, parents=True)
    tmp = src / 'build/streak' / ('preview' if preview else 'app')
    manifest = src / 'AndroidManifest.xml'
    assets = tmp / 'assets'
    assets.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / 'PRIVACY.md', assets / 'PRIVACY.md')
    drawable = tmp / 'res/drawable'
    drawable.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / 'docs/imgs/icon.png', drawable / 'app_icon.png')
    if preview:
        doc = ET.parse(manifest)
        root = doc.getroot()
        ns = '{http://schemas.android.com/apk/res/android}'
        ET.register_namespace('android', ns[1:-1])
        for tag in root.findall('uses-permission'):
            root.remove(tag)
        app = root.find('application')
        app.set(ns+'label', 'Streak Preview')
        app.attrib.pop(ns+'name', None)
        for tag in list(app):
            if tag.get(ns+'name') != '.MainActivity':
                app.remove(tag)
        doc.write(tmp / 'AndroidManifest.xml', encoding='utf-8', xml_declaration=True)
    else:
        for abi, (_, arch) in abis.items():
            binary = tmp / 'jniLibs' / abi
            binary.mkdir(parents=True, exist_ok=True)
            lib = ROOT / 'src/streak-dm/artifacts/android' / abi / 'libstreak_dm.so'
            shutil.copy2(lib, binary)
            run(llvm / ('clang.exe' if win else 'clang'), '--target='+arch+'-linux-android24',
                '-shared', '-fPIC', '-Os', '-Wl,-z,max-page-size=16384', '-Wl,--no-undefined', '-Wl,-s',
                '-I', ROOT / 'src/ios/StreakSaverHost', src / 'bridge.c', '-L', binary, '-lstreak_dm', '-o', binary / 'libbridge.so')
    run(gradle, '-p', src, '--console=plain', '-Ppreview=' + str(preview).lower(), 'assembleRelease')
    aligned, = (src / 'build/outputs/apk/release').glob('*-unsigned.apk')
    version = ET.parse(manifest).getroot().get('{http://schemas.android.com/apk/res/android}versionName')
    target = out / ('StreakPreview.apk' if preview else f'StreakSaver-{version}.apk')
    key = Path(os.getenv('ANDROID_KEYSTORE', str(Path.home() / '.android/debug.keystore')))
    if 'ANDROID_KEYSTORE' not in os.environ and not key.exists():
        key.parent.mkdir(exist_ok=True, parents=True)
        run('keytool', '-genkeypair', '-keystore', key, '-storepass', 'android', '-keypass', 'android',
            '-alias', 'androiddebugkey', '-dname', 'CN=Android Debug,O=Android,C=US', '-keyalg', 'RSA', '-validity', '10000')
    sign = ['java','-jar',bt / 'lib/apksigner.jar']
    pw = 'env:ANDROID_SIGNING_PASSWORD' if 'ANDROID_SIGNING_PASSWORD' in os.environ else 'pass:android'
    run(*sign, 'sign', '--ks', key, '--ks-pass', pw, '--key-pass', pw, '--out', target, aligned)
    run(*sign, 'verify', '--print-certs', target)
    print(target, target.stat().st_size, 'bytes')

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--reuse-rust', action='store_true')
    parser.add_argument('--out', type=Path, default=ROOT / 'build')
    parser.add_argument('--preview', action='store_true')
    args = parser.parse_args()
    build(args.out.resolve(), args.reuse_rust, args.preview)
