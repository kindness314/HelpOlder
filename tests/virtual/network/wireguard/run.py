"""Run the Windows x64 WireGuard smoke using workspace-only caches."""
import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tempfile
import urllib.request
import zipfile

VERSION = 'go1.25.5'
ARCHIVE = VERSION + '.windows-amd64.zip'
# https://go.dev/dl/?mode=json&include=all
SHA256 = 'ae756cce1cb80c819b4fe01b0353807178f532211b47f72d7fa77949de054ebb'
TEST = Path(__file__).resolve().parent
CACHE = TEST.parents[3] / '.android-build' / 'wireguard-go'


def install_go():
    if platform.system() != 'Windows' or platform.machine().lower() not in ('amd64', 'x86_64'):
        raise RuntimeError('Use go test -mod=readonly -v -count=1 . with a local Go toolchain on this platform')
    CACHE.mkdir(parents=True, exist_ok=True)
    target = CACHE / VERSION
    go = target / 'go' / 'bin' / 'go.exe'
    if go.is_file():
        return go
    with tempfile.TemporaryDirectory(dir=CACHE) as temp:
        scratch = Path(temp)
        archive = scratch / ARCHIVE
        with urllib.request.urlopen('https://go.dev/dl/' + ARCHIVE, timeout=30) as remote, archive.open('wb') as out:
            shutil.copyfileobj(remote, out)
        with archive.open('rb') as source:
            if hashlib.file_digest(source, 'sha256').hexdigest() != SHA256:
                raise RuntimeError('Official Go archive SHA-256 mismatch')
        output = scratch / VERSION
        with zipfile.ZipFile(archive) as package:
            package.extractall(output)
        output.rename(target)
    return go


def build_env(go):
    env = os.environ.copy()
    proxy = CACHE / 'module-proxy'
    # Keep Go in readonly module mode. Python uses the workstation's existing
    # HTTPS configuration to fetch only the exact modules pinned by go.sum.
    for line in (TEST / 'go.sum').read_text(encoding='ascii').splitlines():
        module, version, _ = line.split()
        if version.endswith('/go.mod'):
            continue
        for extension in ('info', 'mod', 'zip'):
            artifact = f'{module}/@v/{version}.{extension}'
            destination = proxy / artifact
            if destination.is_file():
                continue
            destination.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.TemporaryDirectory(dir=destination.parent) as temp:
                incoming = Path(temp) / 'download'
                with urllib.request.urlopen('https://proxy.golang.org/' + artifact, timeout=30) as remote, incoming.open('wb') as out:
                    shutil.copyfileobj(remote, out)
                incoming.replace(destination)
    locations = {'GOPATH': 'gopath', 'GOMODCACHE': 'modules', 'GOCACHE': 'build', 'GOTMPDIR': 'tmp'}
    for key, name in locations.items():
        path = CACHE / name
        path.mkdir(exist_ok=True)
        env[key] = str(path)
    env.update(GOROOT=str(go.parents[1]), GOENV='off', GOTOOLCHAIN='local', GOWORK='off',
               GOPROXY=proxy.as_uri(), GOSUMDB='sum.golang.org', GOPRIVATE='',
               GONOSUMDB='', GONOPROXY='', GOFLAGS='', CGO_ENABLED='0')
    return env


if __name__ == '__main__':
    toolchain = install_go()
    subprocess.run([str(toolchain), 'test', '-mod=readonly', '-v', '-count=1', '-timeout=15s', '.'],
                   cwd=TEST, env=build_env(toolchain), check=True)
