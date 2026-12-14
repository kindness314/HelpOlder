import argparse
import re
import subprocess
import sys
import tempfile
from contextlib import contextmanager
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
MEDIA = ('com.ss.android.ugc.aweme', 'com.qiyi.video')
FAMILY = 'cn.helpolder.family'


def parser(description):
    cli = argparse.ArgumentParser(description=description)
    cli.add_argument('--serial', required=True, help='explicit adb emulator serial')
    return cli


class Emulator:
    def __init__(self, serial):
        if not re.fullmatch(r'[a-zA-Z0-9_.:\[\]-]+', serial) or serial.startswith('-'):
            raise ValueError('Invalid adb serial')
        self.adb = ['adb', '-s', serial]
        if self.text('get-state') != 'device':
            raise RuntimeError('The selected device is unavailable')
        # Bind subsequent commands to this connection, even if the serial reconnects.
        devices = subprocess.check_output(['adb', 'devices', '-l'], stderr=subprocess.PIPE).decode().splitlines()
        transports = [field.split(':')[1] for line in devices if line.split()[:2] == [serial, 'device'] for field in line.split() if re.fullmatch(r'transport_id:\d+', field)]
        if len(transports) != 1:
            raise RuntimeError('Unable to identify a unique adb transport')
        self.adb = ['adb', '-t', transports[0]]
        flags = [self.shell('getprop', name) for name in ('ro.kernel.qemu', 'ro.boot.qemu')]
        if '1' not in flags or any(flag not in ('', '1') for flag in flags):
            raise RuntimeError('The selected transport has no consistent QEMU identity')

    def raw(self, *args):
        result = subprocess.run([*self.adb, *args], capture_output=True, timeout=120)
        if result.returncode:
            raise RuntimeError('ADB operation failed: ' + args[0])
        return result.stdout

    def text(self, *args):
        return self.raw(*args).decode('utf8', 'replace').strip()

    def shell(self, *args):
        return self.text('shell', *args)

    def uid(self, package):
        listing = self.shell('cmd', 'package', 'list', 'packages', '-U', '--user', 'current', package)
        match = re.search(r'^package:' + re.escape(package) + r' uid:(\d+)$', listing, re.M)
        if not match:
            raise RuntimeError('Selected media app is unavailable')
        return match[1]

    @contextmanager
    def fixture(self, source, package):
        if 'package:' + package in self.shell('pm', 'list', 'packages', '-u', package).splitlines():
            raise RuntimeError('Fixture package already exists or has retained data')
        sys.path.insert(0, str(ROOT))
        try:
            import build
        finally:
            sys.path.pop(0)
        private = ROOT / '.private' / 'official'
        private.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=private) as tmp:
            apk = build.build(source=HERE / source, output=Path(tmp) / 'probe.apk')
            if 'Success' not in self.text('install', '-R', '--user', 'current', str(apk)).splitlines():
                raise RuntimeError('Fixture installation failed')
            try:
                yield
            finally:
                if 'Success' not in self.text('uninstall', package).splitlines():
                    raise RuntimeError('Temporary fixture cleanup failed')


def artifact_dir():
    root = ROOT / '.private' / 'official'
    root.mkdir(parents=True, exist_ok=True)
    return Path(tempfile.mkdtemp(dir=root))


def playback(device, uid):
    for row in device.shell('dumpsys', 'audio').splitlines():
        if 'state:started' in row and 'u/pid:' + uid + '/' in row and 'USAGE_MEDIA' in row:
            match = re.search(r'\bsessionId:(\d+)\b', row)
            if match and int(match[1]) > 0:
                return match[1]
    return None
