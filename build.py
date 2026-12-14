"""Build the 家人助手 debug APK on Windows with Python 3, JDK 17+ and Android SDK 35.

Run python build.py. SDK components downloaded into .android-build are preferred.
Alternatively supply an SDK with --sdk PATH. Output: build/HelpOlder-debug.apk.
Use --release only with the original signing identity.
"""
import argparse
from contextlib import contextmanager
import errno
import filecmp
import hashlib
import json
import os
import secrets
import shutil
from pathlib import Path
import subprocess
import tempfile
import time
import urllib.request
import zipfile
import zlib

ROOT = Path(__file__).resolve().parent
CACHE = ROOT / '.android-build'
SOURCE = ROOT / 'app/src/main'
OUT = ROOT / 'build'
PRIVATE = ROOT / '.private'
VERSION = '0.6.0'
VERSION_CODE = 6
RELEASE_CERT_SHA256 = '38f3658732b1bd8825c5bd807c7636a5b31b2191bd32618f47979f5b99a75289'


@contextmanager
def file_lock(path):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open('a+b') as lock:
        if os.name == 'nt':
            import msvcrt
            lock.seek(0)
            while True:
                try:
                    msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
                    break
                except OSError as exc:
                    if exc.errno != errno.EACCES:
                        raise
                    time.sleep(0.1)
        else:
            import fcntl
            fcntl.flock(lock, fcntl.LOCK_EX)
        yield  # Closing the handle releases the OS lock, including on process exit.


def archive_matches(path, checksum, algorithm):
    if not path.is_file():
        return False
    sha = hashlib.new(algorithm)
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            sha.update(block)
    return sha.hexdigest() == checksum


def installed_sizes(dest, sizes):
    try:
        return all((dest / name).stat().st_size == size for name, size in sizes.items())
    except (FileNotFoundError, NotADirectoryError):
        return False


def installed_matches(dest, files):
    if not dest.is_dir():
        return False
    for name, info in files.items():
        path = dest / name
        if not path.is_file() or path.stat().st_size != info.file_size:
            return False
        crc = 0
        with path.open('rb') as stream:
            for block in iter(lambda: stream.read(1024 * 1024), b''):
                crc = zlib.crc32(block, crc)
        if crc != info.CRC:
            return False
    return True


def component(directory, name, checksum, *, cache=None, downloads=None, url=None,
              algorithm='sha1', archive_root=None, required=()):
    cache = CACHE if cache is None else Path(cache)
    dest = cache / directory
    root = archive_root or dest.name
    downloads = cache / 'downloads' if downloads is None else Path(downloads)
    archive = downloads / name
    marker = dest / '.archive-checksum'
    identity = [algorithm, checksum, root]
    with file_lock(cache / (name + '.lock')):
        if marker.is_file():
            try:
                receipt = json.loads(marker.read_bytes())
            except (ValueError, UnicodeError):
                receipt = None
            if isinstance(receipt, dict) and receipt.get('archive') == identity:
                sizes = receipt.get('sizes')
                if (isinstance(sizes, dict) and sizes and set(required).issubset(sizes) and
                        installed_sizes(dest, sizes)):
                    return dest
        downloads.mkdir(parents=True, exist_ok=True)
        if not archive_matches(archive, checksum, algorithm):
            with tempfile.TemporaryDirectory(dir=downloads) as temp:
                partial = Path(temp) / name
                urllib.request.urlretrieve(url or 'https://dl.google.com/android/repository/' + name, partial)
                if not archive_matches(partial, checksum, algorithm):
                    raise ValueError(f'Invalid SDK checksum for {name}')
                partial.replace(archive)
        with zipfile.ZipFile(archive) as zipped:
            members = [info for info in zipped.infolist() if not info.is_dir()]
            prefix = root + '/'
            if not members or any(not info.filename.startswith(prefix) for info in members):
                raise ValueError(f'Unexpected SDK archive layout for {name}')
            files = {info.filename[len(prefix):]: info for info in members}
            sizes = {entry: files[entry].file_size for entry in required or files}
            receipt = json.dumps({'archive': identity, 'sizes': sizes}).encode('utf-8')
            if installed_matches(dest, files):
                marker.write_bytes(receipt)
                return dest
            dest.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.TemporaryDirectory(dir=dest.parent) as temp:
                staging = Path(temp)
                zipped.extractall(staging)
                staged = staging / root
                (staged / marker.name).write_bytes(receipt)
                if dest.exists():
                    dest.rename(staging / 'old')
                staged.rename(dest)
        return dest


def signing_pair():
    names = ('debug.jks', 'debug-key-password')
    dest = PRIVATE / 'signing'
    current = tuple(dest / name for name in names)
    legacy = tuple(CACHE / name for name in names)
    with file_lock(PRIVATE / 'signing.lock'):
        if dest.exists():
            if not all(p.is_file() and p.stat().st_size for p in current):
                raise RuntimeError('Incomplete private signing identity')
        else:
            migrating = any(p.exists() for p in legacy)
            if migrating and not all(p.is_file() and p.stat().st_size for p in legacy):
                raise RuntimeError('Incomplete legacy signing identity')
            with tempfile.TemporaryDirectory(dir=PRIVATE) as temp:
                staged = Path(temp) / 'signing'
                staged.mkdir()
                key, password = (staged / name for name in names)
                if migrating:
                    for path in legacy:
                        shutil.copyfile(path, staged / path.name)
                else:
                    password.write_text(secrets.token_hex(24), encoding='ascii')
                    run('keytool', '-genkeypair', '-keystore', key, '-storetype', 'PKCS12',
                        '-storepass:file', password, '-alias', 'debug', '-keyalg', 'RSA',
                        '-keysize', '2048', '-validity', '10000', '-dname', 'CN=HelpOlder Local Debug')
                subprocess.run(['keytool', '-list', '-keystore', key, '-storepass:file', password,
                                '-alias', 'debug'], check=True, stdout=subprocess.DEVNULL)
                staged.rename(dest)
        # Compare both before removing either. A retry can finish an interrupted cleanup.
        for old, new in zip(legacy, current):
            if old.exists() and not filecmp.cmp(old, new, shallow=False):
                raise RuntimeError('Conflicting legacy and private signing identities')
        for old in legacy:
            old.unlink(missing_ok=True)
    return current


def release_pair():
    # Updates must keep the original app certificate. Never generate a new key here.
    directory = PRIVATE / 'signing'
    key, password = directory / 'debug.jks', directory / 'debug-key-password'
    if not key.is_file() or not password.is_file():
        raise FileNotFoundError('Missing original HelpOlder signing identity')
    with tempfile.TemporaryDirectory(dir=PRIVATE) as temp:
        cert = Path(temp) / 'signer.der'
        subprocess.run(['keytool', '-exportcert', '-alias', 'debug', '-keystore', key,
                        '-storepass:file', password, '-file', cert], check=True, stdout=subprocess.DEVNULL)
        if hashlib.sha256(cert.read_bytes()).hexdigest() != RELEASE_CERT_SHA256:
            raise RuntimeError('Unexpected release certificate')
    return key, password


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def build(sdk=None, *, source=SOURCE, output=None, release=False):
    source = Path(source)
    output = Path(output) if output else OUT / (f'HelpOlder-{VERSION}.apk' if release else 'HelpOlder-debug.apk')
    if release and source != SOURCE:
        raise ValueError('Only the main application can be released')
    if sdk:
        sdk = Path(sdk)
        platform = sdk / 'platforms/android-35'
        tools = sdk / 'build-tools/35.0.0'
    else:
        platform = component('platform/android-35', 'platform-35_r02.zip',
                             '0bb560a90a7a2cbd0dd8348224d518b638fe7949', required=('android.jar',))
        tools = component('tools/android-15', 'build-tools_r35_windows.zip',
                          'af059bb67cf7786f45ee0db85e2d24985df1b4b6',
                          required=('aapt2.exe', 'zipalign.exe', 'core-lambda-stubs.jar',
                                    'lib/d8.jar', 'lib/apksigner.jar'))
    android = platform / 'android.jar'
    output.parent.mkdir(parents=True, exist_ok=True)
    key, password = release_pair() if release else signing_pair()
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        work = Path(temp)
        classes = work / 'classes'
        classes.mkdir()
        run(tools / 'aapt2.exe', 'compile', '--dir', source / 'res', '-o', work / 'res.zip')
        run(tools / 'aapt2.exe', 'link', '-I', android, '--manifest', source / 'AndroidManifest.xml',
            '--version-code', str(VERSION_CODE), '--version-name', VERSION, '--java', work / 'gen',
            '-o', work / 'app.apk', work / 'res.zip')
        sources = sorted((source / 'java').rglob('*.java')) + list((work / 'gen').rglob('*.java'))
        bootclasspath = os.pathsep.join(map(str, [tools / 'core-lambda-stubs.jar', android]))
        run('javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-bootclasspath', bootclasspath,
            '-d', classes, *sources)
        run('jar', 'cf', work / 'classes.jar', '-C', classes, '.')
        run('java', '-cp', tools / 'lib/d8.jar', 'com.android.tools.r8.D8', '--min-api', '26',
            '--lib', android, '--output', work, work / 'classes.jar')
        with zipfile.ZipFile(work / 'app.apk', 'a') as apk:
            for dex in sorted(work.glob('classes*.dex')):
                apk.write(dex, dex.name)
        run(tools / 'zipalign.exe', '-f', '4', work / 'app.apk', work / 'aligned.apk')
        signer = tools / 'lib/apksigner.jar'
        signed = work / 'signed.apk'
        run('java', '-jar', signer, 'sign', '--ks', key, '--ks-pass', 'file:' + str(password),
            '--v4-signing-enabled', 'false', '--out', signed, work / 'aligned.apk')
        run('java', '-jar', signer, 'verify', '--verbose', signed)
        if release:
            run(tools / 'zipalign.exe', '-c', '4', signed)
            digest = hashlib.sha256(signed.read_bytes()).hexdigest()
        os.replace(signed, output)
    if release:
        output.with_suffix('.apk.sha256').write_text(f'{digest}  {output.name}\n', encoding='ascii')
    return output


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sdk', type=Path)
    parser.add_argument('--release', action='store_true')
    args = parser.parse_args()
    print(build(args.sdk, release=args.release))
