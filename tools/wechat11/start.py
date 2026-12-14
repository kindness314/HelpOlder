"""Start the preserved Windows Wx11 emulator, restoring its SDK cache if needed."""

import os
from pathlib import Path
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from build import component

CACHE = ROOT / '.android-build' / 'wechat11'
STATE = ROOT / '.private' / 'wechat11'
SDK = CACHE / 'sdk'
PACKAGES = (
    ('emulator-windows_x64-16982698.zip', 'emulator-windows_x64-16982698.zip',
     'bbcf2c400eef89950b947069cc006e421b1e9188c2a9f72e798ed9cba000f9e8', 'emulator',
     ('emulator.exe', 'qemu/windows-x86_64/qemu-system-x86_64-headless.exe')),
    ('platform-tools.zip', 'platform-tools_r37.0.3-win.zip',
     '89d108360a3bf2924d3bea837239edaccc22fd6ff5befd3787c4348a9fe4f09d', 'platform-tools',
     ('adb.exe', 'AdbWinApi.dll', 'AdbWinUsbApi.dll')),
    ('x86_64-30_r16.zip', 'sys-img/google_apis/x86_64-30_r16.zip',
     'daae27654be74ae83a484daea4db2c0c77b4f4ad661a645bd5f36d96ce03e4d5',
     'system-images/android-30/google_apis/x86_64',
     ('system.img', 'vendor.img', 'kernel-ranchu', 'ramdisk.img', 'userdata.img', 'encryptionkey.img')),
)


def restore_sdk(cache=CACHE):
    for filename, url, checksum, directory, required in PACKAGES:
        component(Path('sdk') / directory, filename, checksum, cache=cache,
                  url='https://dl.google.com/android/repository/' + url,
                  algorithm='sha256', required=required)


def main():
    avds = STATE / 'avds'
    avd = avds / 'Wx11.avd'
    for path in (avds / 'Wx11.ini', avd / 'config.ini', avd / 'userdata-qemu.img',
                 avd / 'encryptionkey.img', STATE / 'user' / 'adbkey'):
        if not path.is_file():
            raise SystemExit(f'Missing preserved Wx11 state: {path}')
    temp = CACHE / 'temp'
    temp.mkdir(parents=True, exist_ok=True)
    restore_sdk()
    env = dict(os.environ, ANDROID_HOME=str(SDK), ANDROID_SDK_ROOT=str(SDK),
               ANDROID_USER_HOME=str(STATE / 'user'), ANDROID_EMULATOR_HOME=str(STATE / 'user'),
               ANDROID_AVD_HOME=str(avds), TEMP=str(temp), TMP=str(temp))
    return subprocess.call([SDK / 'emulator/emulator.exe', '-avd', 'Wx11', '-port', '5588',
                            '-no-window', '-no-snapshot', '-no-audio', '-gpu',
                            'swiftshader_indirect', '-no-boot-anim'], env=env)


if __name__ == '__main__':
    raise SystemExit(main())
