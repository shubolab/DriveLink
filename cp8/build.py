"""Offline Android 13 projection bridge. Run BRIDGE_SDK=/path/to/sdk python3 -B build.py. Requires only a local Android SDK and JDK."""
import hashlib
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import zipfile

BUILD = Path(__file__).resolve().parent
SRC = BUILD / 'src'
SDK_DEFAULT = Path.home() / 'Library/Android/sdk'
SDK = Path(os.getenv('BRIDGE_SDK', os.getenv('ANDROID_HOME', SDK_DEFAULT)))
TOOLS = SDK / 'build-tools' / os.getenv('BRIDGE_TOOLS', '35.0.0')
ANDROID = SDK / 'platforms' / os.getenv('BRIDGE_PLATFORM', 'android-34') / 'android.jar'
LOCAL = BUILD.parent / 'cp8-local' / 'build'
APK = LOCAL / 'DriveLink-CP-0.1.apk'
KEY = LOCAL / 'cp8.p12'
PASSWORD = LOCAL / 'cp8.password'


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def run(*args, capture=False):
    result = subprocess.run(list(map(str, args)), check=True, stdout=subprocess.PIPE if capture else None)
    return result.stdout.decode('utf-8', 'replace') if capture else None


def sign(tmp):
    require(KEY.is_file() == PASSWORD.is_file(), 'Recover both cp8.p12 and cp8.password before rebuilding.')
    if not KEY.exists():
        pwd = tmp / 'password'
        pwd.write_text(secrets.token_hex(24) + '\n', encoding='ascii')
        run('keytool', '-genkeypair', '-storetype', 'PKCS12', '-keystore', tmp/'cp8.p12',
            '-alias', 'cp8', '-storepass:file', pwd, '-keyalg', 'RSA', '-keysize', '2048',
            '-sigalg', 'SHA256withRSA', '-validity', '7300', '-dname', 'CN=DriveLink CP Local')
        (tmp/'cp8.p12').replace(KEY)
        pwd.replace(PASSWORD)
    signed = tmp / 'signed.apk'
    run(TOOLS/'apksigner', 'sign', '--ks', KEY, '--ks-key-alias', 'cp8',
        '--ks-pass', 'file:' + str(PASSWORD), '--v4-signing-enabled', 'false',
        '--out', signed, tmp/'aligned.apk')
    run(TOOLS/'apksigner', 'verify', '--verbose', '--print-certs', signed)
    run(TOOLS/'zipalign', '-c', '4', signed)
    meta = run(TOOLS/'aapt', 'dump', 'badging', signed, capture=True)
    for marker in ["package: name='io.shubolab.cp8'", "sdkVersion:'33'", "targetSdkVersion:'33'",
                   "application-label:'DriveLink CP'",
                   "launchable-activity: name='io.shubolab.bridge.CpActivity'",
                   "uses-feature: name='android.hardware.usb.accessory'"]:
        require(marker in meta, 'Missing manifest entry: ' + marker)
    import re
    permissions = set(re.findall(r"uses-permission: name='([^']+)'", meta))
    expected = {'android.permission.' + x for x in ('POST_NOTIFICATIONS','FOREGROUND_SERVICE','RECORD_AUDIO')}
    require(permissions == expected, f'Unexpected Android permissions: {permissions}')
    signed.replace(APK)
    print('APK:', APK)
    print('SHA-256:', hashlib.sha256(APK.read_bytes()).hexdigest())


def build(tmp):
    classes = tmp / 'classes'
    dex = tmp / 'dex'
    classes.mkdir()
    dex.mkdir()
    files = sorted(SRC.glob('*.java'))
    names = ('CpActivity', 'CpService', 'DiTouch')
    for name in names:
        require(SRC / (name + '.java') in files, f'Missing src/{name}.java')
    boot = os.pathsep.join(map(str, [ANDROID, TOOLS/'core-lambda-stubs.jar']))
    run('javac', '-encoding', 'UTF-8', '-proc:none', '-Xlint:-options', '-source', '8', '-target', '8',
        '-bootclasspath', boot, '-classpath', classes, '-d', classes, *files)
    run(TOOLS/'d8', '--release', '--lib', ANDROID, '--min-api', '33', '--output', dex,
        *sorted(classes.rglob('*.class')))
    require(sorted(p.name for p in dex.glob('*.dex')) == ['classes.dex'], 'Expected a single classes.dex.')
    data = (dex/'classes.dex').read_bytes()
    for name in names:
        require(f'Lio/shubolab/bridge/{name};'.encode() in data, f'Missing {name} in classes.dex.')
    base = tmp / 'base.apk'
    run(TOOLS/'aapt2', 'compile', '--dir', BUILD/'res', '-o', tmp/'res.zip')
    run(TOOLS/'aapt2', 'link', '--manifest', BUILD/'AndroidManifest.xml', '-I', ANDROID, '-o', base, tmp/'res.zip')
    with zipfile.ZipFile(base, 'a') as apk:
        apk.writestr(zipfile.ZipInfo('classes.dex', (2000, 1, 1, 0, 0, 0)), data)
    run(TOOLS/'zipalign', '-f', '4', base, tmp/'aligned.apk')
    sign(tmp)


if __name__ == '__main__':
    os.umask(0o077)
    require(ANDROID.is_file() and (TOOLS/'aapt2').is_file(),
            f'Check BRIDGE_SDK, BRIDGE_PLATFORM and BRIDGE_TOOLS. Tried {SDK}.')
    require(SRC.parent not in LOCAL.resolve().parents, 'Store signing keys outside the source tree.')
    LOCAL.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=LOCAL) as temp:
        build(Path(temp))
