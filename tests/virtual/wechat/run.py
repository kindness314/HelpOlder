"""Run the QA voice or video fixture on a disposable Android emulator user.

python -B tests/virtual/wechat/run.py --serial SERIAL [--sdk SDK] [--mode voice|video]
Requires ADB, JDK 17+, Android SDK 35, an installed HelpOlder APK, and a
stock emulator that supports secondary users and launcher shortcut pinning.
"""

import argparse
from contextlib import ExitStack
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
from uuid import uuid4
import xml.etree.ElementTree as ET

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[2]))
import build

APP = 'cn.helpolder.family'
FIXTURE = 'com.tencent.mm'
SERVICE = f'{APP}/.AssistService'
REMARK = 'HelpOlderQAExactRemark'


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def until(check, message, seconds=18):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        result = check()
        if result is not None and result is not False:
            return result
        time.sleep(0.15)
    raise RuntimeError(message)


def bounds(node):
    coords = tuple(map(int, re.findall(r'-?\d+', node.get('bounds', ''))))
    require(len(coords) == 4, 'Invalid accessibility node bounds')
    return coords


class Device:
    def __init__(self, serial):
        self.serial = serial
        self.dump_path = '/data/local/tmp/helpolder-qa-wechat-' + uuid4().hex + '.xml'

    def adb(self, *args, timeout=45):
        command = ['adb', '-s', self.serial, *map(str, args)]
        result = subprocess.run(command, capture_output=True, timeout=timeout,
                                encoding='utf-8', errors='replace')
        if result.returncode:
            raise RuntimeError(f'ADB {args[0]} failed: {(result.stderr or result.stdout).strip()}')
        return result.stdout.strip()

    def shell(self, *args):
        return self.adb('shell', *args)

    def ui(self):
        output = self.shell('uiautomator', 'dump', self.dump_path)
        if 'dumped to' not in output:
            return []
        return list(ET.fromstring(self.adb('exec-out', 'cat', self.dump_path)).iter('node'))

    def tap(self, node):
        x1, y1, x2, y2 = bounds(node)
        require(x2 > x1 and y2 > y1, 'Cannot tap an empty UI node')
        self.shell('input', 'tap', (x1 + x2) // 2, (y1 + y2) // 2)

    def key(self, key):
        self.shell('input', 'keyevent', key)

    def text(self, text):
        self.shell('input', 'text', text)

    def find(self, label, package):
        matches = [node for node in self.ui() if node.get('package') == package
                   and label in (node.get('text'), node.get('content-desc'))]
        require(len(matches) <= 1, f'Ambiguous UI node {label!r} in {package}')
        return matches[0] if matches else None

    def shown(self, label, package):
        return until(lambda: self.find(label, package), f'Missing {label!r} in {package}')

    def scroll(self, node):
        x1, y1, x2, y2 = bounds(node)
        x = (x1 + x2) // 2
        self.shell('input', 'swipe', x, y1 + (y2 - y1) * 4 // 5,
                   x, y1 + (y2 - y1) // 4, 350)

    def press(self, label, package=APP):
        for _ in range(5):
            nodes = self.ui()
            matches = [node for node in nodes if node.get('package') == package
                       and node.get('text') == label
                       and node.get('clickable') == 'true']
            require(len(matches) <= 1, f'Ambiguous control {label!r}')
            if matches:
                self.tap(matches[0])
                return
            scroller = next((node for node in nodes if node.get('package') == package
                             and node.get('scrollable') == 'true'), None)
            if scroller is not None:
                self.scroll(scroller)
        raise RuntimeError(f'No clickable control {label!r} in {package}')

    def current_user(self):
        return int(self.shell('am', 'get-current-user'))

    def switch_user(self, user):
        self.shell('am', 'switch-user', user)
        until(lambda: self.current_user() == user, f'Android did not switch to user {user}')

    def require_safe_target(self):
        qemu = (self.shell('getprop', 'ro.kernel.qemu'), self.shell('getprop', 'ro.boot.qemu'))
        require('1' in qemu, 'Refusing a non-emulator ADB target')
        users = re.findall(r'UserInfo\{(\d+):', self.shell('pm', 'list', 'users'))
        require(users, 'Could not enumerate Android users to verify that WeChat is absent')
        for user in users:
            packages = self.shell('pm', 'list', 'packages', '-u', '--user', user).splitlines()
            require(f'package:{FIXTURE}' not in packages,
                    f'Refusing to replace package {FIXTURE}, present for Android user {user}')
        require(f'package:{APP}' in self.shell('pm', 'list', 'packages', '-u').splitlines(),
                'Install the HelpOlder APK on the emulator before running this smoke')

    def home_component(self, user):
        result = self.shell('cmd', 'package', 'resolve-activity', '--user', user, '--brief',
                            '-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.HOME')
        component = result.splitlines()[-1]
        require('/' in component, f'No HOME activity for Android user {user}')
        return component

    def remove_test_user(self, user):
        until(lambda: self.current_user() != user, 'Disposable user is still active')
        require('Success' in self.shell('pm', 'remove-user', user), 'Could not remove disposable user')
        until(lambda: f'UserInfo{{{user}:' not in self.shell('pm', 'list', 'users'),
              f'Could not remove disposable Android user {user}')


def create_contact_and_pin(device, user, name, launcher, mode):
    require(device.find(name, launcher) is None, 'Unexpected existing synthetic launcher shortcut')
    device.shell('am', 'start', '-W', '--user', user, '-n', f'{APP}/.MainActivity')
    device.tap(device.shown('＋ 添加家人', APP))
    device.press('微信视频' if mode == 'video' else '微信语音')

    for index, text in enumerate((name, REMARK)):
        editors = [node for node in device.ui() if node.get('package') == APP
                   and node.get('class') == 'android.widget.EditText']
        require(len(editors) == 2, 'Expected two visible fields on the family contact form')
        device.tap(editors[index])
        device.text(text)
        device.key('KEYCODE_BACK')
    if mode == 'video':
        device.press('微信语音')
        device.shown(REMARK, APP)
        device.press('微信视频')
        device.shown(REMARK, APP)
    device.press('保存并添加到桌面')

    def confirmation():
        labels = {'add', 'add automatically', 'add to home screen', '添加', '自动添加', '添加到主屏幕'}
        matches = [node for node in device.ui() if node.get('package') == launcher
                   and node.get('clickable') == 'true'
                   and (node.get('resource-id', '').endswith('/id/add_automatically')
                        or node.get('text', '').strip().casefold() in labels)]
        require(len(matches) <= 1, 'Ambiguous shortcut pin confirmation')
        return matches[0] if matches else None

    device.tap(until(confirmation, 'Launcher did not offer a shortcut pin confirmation'))
    device.key('KEYCODE_HOME')
    device.shown(name, launcher)


def run(serial, sdk, mode):
    device = Device(serial)
    device.require_safe_target()
    original_user = device.current_user()
    home = device.home_component(original_user)
    launcher = home.split('/', 1)[0]
    require(launcher not in (APP, FIXTURE, 'android'), 'Could not resolve the stock launcher')
    name = 'QAVoice' + uuid4().hex[:5]
    with ExitStack() as cleanup, tempfile.TemporaryDirectory(dir=HERE) as tmp:
        cleanup.callback(device.shell, 'rm', '-f', device.dump_path)
        apk = build.build(sdk, source=HERE / 'fixture', output=Path(tmp) / 'wechat-voice.apk')
        result = device.shell('pm', 'create-user', name)
        user_match = re.fullmatch(r'Success: created user id (\d+)', result)
        require(user_match, f'Could not create an isolated Android user: {result}')
        user = int(user_match[1])

        def remove_user():
            device.switch_user(original_user)
            device.remove_test_user(user)

        cleanup.callback(remove_user)
        result = device.shell('cmd', 'package', 'install-existing', '--user', user, APP)
        require('installed for user' in result, f'Could not enable installed HelpOlder for user {user}')
        device.require_safe_target()
        result = device.adb('install', '--user', user, apk)
        require('Success' in result, 'QA fixture install failed')
        cleanup.callback(device.adb, 'uninstall', FIXTURE)
        device.shell('settings', '--user', user, 'put', 'secure', 'user_setup_complete', 1)
        device.shell('am', 'start-user', '-w', user)
        if device.home_component(user) != home:
            for package in ('com.google.android.setupwizard', 'com.google.android.sdksetup',
                            'com.google.android.googlesdksetup'):
                if device.home_component(user).startswith(package + '/'):
                    device.shell('pm', 'disable-user', '--user', user, package)
            device.shell('cmd', 'package', 'set-home-activity', '--user', user, home)
        require(device.home_component(user) == home, 'Disposable user did not resolve the stock launcher')
        device.switch_user(user)
        # The new user's lock screen can appear after am reports the switch.
        def launcher_ready():
            device.key('KEYCODE_WAKEUP')
            device.shell('wm', 'dismiss-keyguard')
            device.key('KEYCODE_HOME')
            return any(node.get('package') == launcher for node in device.ui())

        until(launcher_ready, 'Disposable user did not reach the unlocked launcher')
        create_contact_and_pin(device, user, name, launcher, mode)
        # UI dumps suppress accessibility and resize the home status panel.
        device.shell('settings', '--user', user, 'put', 'secure', 'enabled_accessibility_services', SERVICE)
        device.shell('settings', '--user', user, 'put', 'secure', 'accessibility_enabled', 1)
        result = device.adb('shell', 'am', 'instrument', '-w', '--user', user,
                            '-e', 'shortcut', name, '-e', 'launcher', launcher, '-e', 'mode', mode,
                            f'{FIXTURE}/.VoiceSmoke', timeout=100)
        print(result, flush=True)
        require('INSTRUMENTATION_CODE: -1' in result, 'Synthetic WeChat smoke failed')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--sdk', type=Path)
    parser.add_argument('--mode', choices=('voice', 'video'), default='voice')
    args = parser.parse_args()
    run(args.serial, args.sdk, args.mode)
