"""Build a small native Android APK using Kotlin, R8 and the Android SDK."""
import argparse
import os
import platform
import shutil
import subprocess
import sys
import tempfile
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
src = ROOT / 'src/android'
sdk = Path(os.environ['ANDROID_HOME'])
ndk = Path(os.environ['ANDROID_NDK_HOME'])
android = sdk / 'platforms/android-35/android.jar'
win = os.name == 'nt'
bt = sdk / 'build-tools/35.0.0'
compiler = Path(shutil.which('kotlinc.bat' if win else 'kotlinc')).resolve()
kotlin = compiler.parents[1] / 'lib/kotlin-stdlib.jar'
host = {'Darwin': 'darwin', 'Windows': 'windows', 'Linux': 'linux'}[platform.system()]
llvm = ndk / 'toolchains/llvm/prebuilt' / (host + '-x86_64') / 'bin'
abis = {'arm64-v8a': ('android-arm64', 'aarch64'), 'x86_64': ('android-x64', 'x86_64')}

def run(*args):
    subprocess.run(list(map(str, args)), check=True)

def tool(name):
    return bt / (name + ('.exe' if win else ''))

def build(out, fast, preview):
    if not fast:
        run(sys.executable, ROOT / 'scripts/build-messaging.py', 'android', '--rids', ';'.join(v[0] for v in abis.values()))
    out.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(dir=out) as work:
        tmp = Path(work)
        for abi, (_, arch) in abis.items():
            binary = tmp / 'lib' / abi
            binary.mkdir(parents=True)
            lib = ROOT / 'src/streak-dm/artifacts/android' / abi / 'libstreak_dm.so'
            shutil.copy2(lib, binary)
            run(llvm / ('clang.exe' if win else 'clang'), '--target='+arch+'-linux-android24',
                '-shared', '-fPIC', '-Os', '-Wl,-z,max-page-size=16384', '-Wl,--no-undefined', '-Wl,-s',
                '-I', ROOT / 'src/ios/StreakSaverHost', src / 'bridge.c', '-L', binary, '-lstreak_dm', '-o', binary / 'libbridge.so')
        drawable = tmp / 'res/drawable'
        drawable.mkdir(parents=True)
        shutil.copyfile(ROOT / 'docs/imgs/icon.png', drawable / 'app_icon.png')
        run(tool('aapt2'), 'compile', '--dir', tmp / 'res', '-o', tmp / 'resources.zip')
        raw = tmp / 'app.apk'
        manifest = src / 'AndroidManifest.xml'
        sources = src / 'kotlin'
        if preview:
            doc = ET.parse(manifest)
            root = doc.getroot()
            ns = '{http://schemas.android.com/apk/res/android}'
            package = root.attrib['package']
            root.set('package', package + '.preview')
            for tag in root.findall('uses-permission'):
                root.remove(tag)
            app = root.find('application')
            app.set(ns+'label', 'Streak Preview')
            for tag in list(app):
                if tag.get(ns+'name') == '.MainActivity':
                    tag.set(ns+'name', package + '.MainActivity')
                else:
                    app.remove(tag)
            manifest = tmp / 'AndroidManifest.xml'
            doc.write(manifest, encoding='utf-8', xml_declaration=True)
            sources = shutil.copytree(sources, tmp / 'kotlin')
            flag = sources / 'Preview.kt'
            import re
            text, n = re.subn(r'const val enabled\s*=\s*false', 'const val enabled = true', flag.read_text(encoding='utf-8'))
            assert n == 1
            flag.write_text(text, encoding='utf-8')
        run(tool('aapt2'), 'link', '-I', android, '--manifest', manifest,
            '-o', raw, tmp / 'resources.zip')
        jar = tmp / 'app.jar'
        run(compiler, sources, '-cp', android, '-jvm-target', '1.8', '-d', jar)
        run('java', '-Xmx1800m', '-cp', bt / 'lib/d8.jar', 'com.android.tools.r8.R8',
            '--release', '--min-api', '24', '--lib', android, '--pg-conf', src / 'keep.pro',
            '--output', tmp, jar, kotlin)
        with zipfile.ZipFile(raw, 'a', compression=zipfile.ZIP_DEFLATED) as z:
            for f in [*tmp.glob('classes*.dex'), *tmp.glob('lib/*/*.so')]:
                z.write(f, f.relative_to(tmp).as_posix())
            z.write(ROOT / 'PRIVACY.md', 'assets/PRIVACY.md')
        aligned = tmp / 'aligned.apk'
        run(tool('zipalign'), '-f', '-P', '16', '4', raw, aligned)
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
