"""Build an independent local receiver with an unmodified runtime from MiAuto 0.1.4."""
import hashlib, os, secrets, shutil, subprocess, sys, tempfile, zipfile
from pathlib import Path

BUILD = Path(__file__).resolve().parent
ROOT = BUILD.parent
os.umask(0o077)
DEFAULT = ROOT.parent / 'miauto-input'
UP = Path(os.environ.get('MIAUTO_DIR', DEFAULT))
APK = Path(os.environ.get('MIAUTO_APK', UP / 'upstream.apk')).resolve()
STUBS = Path(os.environ.get('ICCOA_STUBS', UP / 'src/app/stubs/icar-sdk-stubs.jar')).resolve()
SDK = Path(os.environ.get('BRIDGE_SDK', UP / 'sdk' if (UP / 'sdk').is_dir() else os.environ.get('ANDROID_HOME', 'sdk')))
TOOLS = SDK / 'build-tools' / os.environ.get('BRIDGE_TOOLS','35.0.0')
ANDROID = SDK / 'platforms' / os.environ.get('BRIDGE_PLATFORM','android-34') / 'android.jar'
LOCAL = Path(os.environ.get('BRIDGE_LOCAL', ROOT.parent / 'bridge-local')).resolve()
SRC = Path(os.environ.get('BRIDGE_SRC', ROOT / 'android')).resolve()
USB = ROOT / 'usb' / 'AoaTransport.java'
RUNTIME = ['classes.dex', 'classes2.dex', 'classes3.dex', 'assets/ccd.data', 'assets/LICENSE']
ACTIVITY = b'Lio/shubolab/bridge/BridgeActivity;'
KEY = LOCAL / 'local.p12'
PASSWORD = LOCAL / 'local.password'
TARGET = LOCAL / 'DriveLinkBridge.apk'

def require(cond, msg):
    if not cond:
        raise SystemExit(msg)

def run(*args, capture=False):
    cmd = [str(a) for a in args]
    r = subprocess.run(cmd, check=True, stdout=subprocess.PIPE if capture else None)
    return r.stdout.decode('utf-8', errors='replace') if capture else None

def check_sha(path, expected):
    require(path.is_file(), f'Missing input: {path}')
    require(hashlib.sha256(path.read_bytes()).hexdigest() == expected, f'Input mismatch: {path}')

def add(z, name, data, stored=False):
    meta = zipfile.ZipInfo(name, date_time=(2000, 1, 1, 0, 0, 0))
    z.writestr(meta, data, compress_type=zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED, compresslevel=None if stored else 5)

def package(work):
    java = work / 'gen'
    classes = work / 'classes'
    dex = work / 'dex'
    res = work / 'res'
    for d in (java, classes, dex):
        d.mkdir()
    shutil.copytree(BUILD / 'res', res)
    if (SRC / 'res').is_dir():
        shutil.copytree(SRC / 'res', res, dirs_exist_ok=True)
    run(TOOLS/'aapt2','compile','--dir',res,'-o',work/'compiled.zip')
    run(TOOLS/'aapt2','link','--manifest',BUILD/'AndroidManifest.xml','-I',ANDROID,
        '--java',java,'-o',work/'base.apk',work/'compiled.zip')
    sources = sorted(SRC.rglob('*.java'))
    require(sources, f'No Android Java files found under {SRC}')
    if USB.is_file() and os.environ.get('BRIDGE_SKIP_USB') != '1':
        sources.append(USB)
    sources += sorted(java.rglob('*.java'))
    run('javac','-encoding','UTF-8','-proc:none','-source','8','-target','8','-Xlint:-options',
        '-classpath',os.pathsep.join(map(str,[ANDROID,STUBS])),'-d',classes,*sources)
    run(TOOLS/'d8','--lib',ANDROID,'--classpath',STUBS,'--min-api','29',
        '--output',dex,*sorted(classes.rglob('*.class')))
    require([p.name for p in dex.glob('*.dex')]==['classes.dex'], 'Expected a single bridge dex')
    extra = (dex/'classes.dex').read_bytes()
    require(ACTIVITY in extra,'Entry point io.shubolab.bridge.BridgeActivity is missing')
    with zipfile.ZipFile(APK) as apk, zipfile.ZipFile(work/'base.apk') as base, zipfile.ZipFile(work/'packed.apk','w') as out:
        libs = sorted(n for n in apk.namelist() if n.startswith('lib/arm64-v8a/') and n.endswith('.so'))
        require(len(libs)==10,'Unexpected arm64 library set')
        for n in sorted(base.namelist()):
            add(out,n,base.read(n),n=='resources.arsc')
        for n in RUNTIME+libs:
            add(out,n,apk.read(n))
        add(out,'classes4.dex',extra)
    run(TOOLS/'zipalign','-f','-P','16','4',work/'packed.apk',work/'aligned.apk')
    require(KEY.exists()==PASSWORD.exists(), 'Incomplete signing identity. Recover both local.p12 and local.password.')
    if not KEY.exists():
        password = work/'password'
        password.write_text(secrets.token_hex(24)+'\n',encoding='ascii')
        run('keytool','-genkeypair','-alias','bridge','-storetype','PKCS12','-keystore',work/'local.p12',
            '-storepass:file',password,'-keyalg','RSA','-keysize','2048','-sigalg','SHA256withRSA',
            '-validity','7300','-dname','CN=DriveLink Bridge Local')
        (work/'local.p12').replace(KEY)
        password.replace(PASSWORD)
    signed = work/'signed.apk'
    run(TOOLS/'apksigner','sign','--ks',KEY,'--ks-pass','file:'+str(PASSWORD),
        '--ks-key-alias','bridge','--v4-signing-enabled','false','--out',signed,work/'aligned.apk')
    run(TOOLS/'apksigner','verify','--verbose','--print-certs',signed)
    run(TOOLS/'zipalign','-c','-P','16','4',signed)
    meta=run(TOOLS/'aapt','dump','badging',signed,capture=True)
    for token in ["package: name='io.shubolab.bridge'", "launchable-activity: name='io.shubolab.bridge.BridgeActivity'", "native-code: 'arm64-v8a'"]:
        require(token in meta, f'Missing APK metadata {token}')
    with zipfile.ZipFile(APK) as src, zipfile.ZipFile(signed) as out:
        require(len(out.namelist())==len(set(out.namelist())),'Duplicate zip entries')
        require(out.read('classes4.dex')==extra,'Local dex changed during signing')
        for n in RUNTIME+libs:
            require(src.read(n)==out.read(n), 'Runtime entry differs: '+n)
    signed.replace(TARGET)
    print(f'APK: {TARGET}\nSHA-256: {hashlib.sha256(TARGET.read_bytes()).hexdigest()}')

def main():
    check_sha(APK,'dbbf30aba2b80afa9e4a4f8a8a6a9c7979b4b27f4df1bf5046265458a2c96b96')
    check_sha(STUBS,'224fc1f5014f50a8f1670eb42f3c80625a2978ba5299fde2480a3c49eee2c242')
    require(ANDROID.is_file() and (TOOLS/'aapt2').is_file(), f'Android SDK not found. Set BRIDGE_SDK, BRIDGE_PLATFORM and BRIDGE_TOOLS. Tried {SDK}.')
    require(LOCAL!=ROOT and ROOT not in LOCAL.parents,'BRIDGE_LOCAL must be outside the source tree.')
    LOCAL.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='temp-',dir=LOCAL) as tmp:
        package(Path(tmp))

if __name__=='__main__':
    main()
