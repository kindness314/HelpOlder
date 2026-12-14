import argparse
from contextlib import ExitStack
from pathlib import Path
import time

from remote_device import adb, shell, click, nodes, tapnode, clean, select_emulator

ROOT = Path(__file__).resolve().parents[3]
RUSTDESK = 'com.carriez.flutter_hbb'
MAIN = 'cn.helpolder.family/.MainActivity'


def main(serial, apk):
    select_emulator(serial)
    with ExitStack() as cleanup:
        cleanup.callback(clean)
        packages = shell('pm', 'list', 'packages', RUSTDESK).splitlines()
        if 'package:' + RUSTDESK not in packages:
            adb('install', str(ROOT / apk))
            cleanup.callback(adb, 'uninstall', RUSTDESK)
        shell('am', 'start', '-W', '-n', MAIN)
        click('添加求助快捷方式')
        confirm = next(n for n in nodes() if n.get('clickable') == 'true'
                       and n.get('package', '').endswith('launcher')
                       and ('add' in n.get('text', '').lower() or '添加' in n.get('text', '')))
        tapnode(confirm)
        time.sleep(.6)
        state = shell('dumpsys', 'shortcut')
        assert 'shortLabel=找家人帮忙' in state and '.RemoteAssistActivity' in state
        print('PASS Android launcher pinned help shortcut', flush=True)
        shell('am', 'start', '-W', '-n', MAIN)
        click('找家人帮忙')
        click('异地协助（RustDesk）')
        click('打开 RustDesk')
        time.sleep(.6)
        activities = shell('dumpsys', 'activity', 'activities').splitlines()
        assert any('topResumedActivity=' in line and RUSTDESK in line for line in activities)
        print('PASS help entry opened RustDesk', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description='Verify RustDesk launch and pin a help shortcut on a disposable QEMU launcher. The shortcut remains after the test.')
    parser.add_argument('--serial', required=True)
    parser.add_argument('--apk', type=Path, default=Path('.android-build/downloads/rustdesk-1.5.3-x86_64-signed.apk'),
                        help='Official RustDesk APK path relative to the workspace, used only if absent on the emulator')
    args = parser.parse_args()
    main(args.serial, args.apk)
