"""Smoke an existing HelpOlder install on a disposable Android emulator.

Run with a booted, unlocked AVD at user 0, using a synthetic-data-only profile
that already has HelpOlder installed. No root is needed. The runner builds
its own UI probe and player with build.py, optionally with --sdk PATH. It
restores audio UI switches, any temporary Phone grant, and user-0 accessibility
settings on exit. The emulator dialer may keep a synthetic call-history entry.
"""
import argparse
import base64
from contextlib import ExitStack
import re
from pathlib import Path
import runpy
import shlex
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
import uuid

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
APP = 'cn.helpolder.family'
PLAYER = 'com.qiyi.video'
PROBE = 'cn.helpolder.virtual.uiprobe'
PHONE = 'android.permission.READ_PHONE_STATE'
NUMBER = '2025550142'  # Reserved fictional NANP subscriber; used only in the local console.
CALL_WAIT = '等待系统电话或微信通话'
MEDIA_WAIT = '等待媒体播放'
MEDIA_FAILURES = {'系统或播放器未允许处理此音频会话', '系统未启用音频增益',
                  '检测到外接设备，已停止增益，等待播放器重新开放会话'}
EFFECT_TYPE = '(?:7261676f-6d75-7369-6364-28e2fd3ac39e|fe3199be-aed0-413f-87bb-11260eb63cf1)'
EFFECT_ROW = re.compile(r'^\s*Session State Registered Internal Enabled Suspended:\s*$\n'
                        r'[ \t]*(\d+)\s+\d+\s+[yn]\s+[yn]\s+([yn])\s+([yn])', re.MULTILINE)


class SmokeError(Exception):
    pass


class Unsupported(SmokeError):
    pass


def require(condition, message):
    if not condition:
        raise SmokeError(message)


def until(read, matches, description, timeout=20):
    expires = time.monotonic() + timeout
    while True:
        value = read()
        if matches(value):
            return value
        if time.monotonic() >= expires:
            raise SmokeError(f'{description}; last observation {value!r}')
        time.sleep(0.4)


class Device:
    def __init__(self, adb, serial):
        require(bool(serial.strip()), 'Pass an explicit emulator serial')
        self.command = (adb, '-s', serial)

    def run(self, *args, missing=False, timeout=15):
        try:
            result = subprocess.run((*self.command, *map(str, args)), capture_output=True,
                                    encoding='utf-8', errors='replace', timeout=timeout)
        except (OSError, subprocess.TimeoutExpired) as error:
            raise SmokeError(f'ADB {args[0]}: {error}') from error
        if result.returncode:
            diagnostic = (result.stderr.strip() or result.stdout.strip()).splitlines()
            if missing and any('No such file or directory' in line for line in diagnostic):
                return ''
            raise SmokeError(f'ADB {args[0]} failed: {diagnostic[0] if diagnostic else result.returncode}')
        return result.stdout.strip()

    def shell(self, *args, **options):
        return self.run('shell', shlex.join(map(str, args)), **options)

    def gsm(self, *args):
        lines = self.run('emu', 'gsm', *args).splitlines()
        require(lines and lines[-1] == 'OK' and not any(line.startswith('KO') for line in lines),
                f'Emulator console rejected gsm {args[0]}')
        return lines[:-1]

    def guard(self):
        require(self.run('get-state') == 'device', 'Emulator is not online')
        require(any(self.shell('getprop', prop) == '1' for prop in ('ro.kernel.qemu', 'ro.boot.qemu')),
                'Device did not report QEMU')
        require(self.shell('getprop', 'sys.boot_completed') == '1', 'Finish booting the AVD first')
        require(self.shell('am', 'get-current-user') == '0', 'Switch the disposable AVD to user 0')
        self.require_idle()

    def call_states(self):
        output = self.shell('dumpsys', 'telephony.registry')
        return tuple(int(state) for state in re.findall(r'^\s*mCallState=(\d+)\b', output, re.MULTILINE))

    def require_idle(self):
        require(not self.gsm('list'), 'Emulator console already has a call')
        states = self.call_states()
        require(states and not any(states), f'Android telephony is not idle or unavailable: {states}')

    def prepare_app(self, cleanup, needs_phone):
        require(self.shell('pm', 'path', '--user', '0', APP).startswith('package:'),
                'Install HelpOlder on the AVD before running the smoke')
        if needs_phone:
            package = self.shell('dumpsys', 'package', APP)
            permission = re.search(rf'^\s*{re.escape(PHONE)}:\s+granted=(true|false)\b', package, re.MULTILINE)
            require(permission, 'HelpOlder Phone runtime permission was not reported')
            if permission[1] == 'false':
                cleanup.callback(self.shell, 'pm', 'revoke', '--user', '0', APP, PHONE)
                self.shell('pm', 'grant', '--user', '0', APP, PHONE)
        settings = ('settings', '--user', '0')
        enabled = self.shell(*settings, 'get', 'secure', 'accessibility_enabled')
        services = self.shell(*settings, 'get', 'secure', 'enabled_accessibility_services')
        component = f'{APP}/.AssistService'
        components = [] if services in ('', 'null') else services.split(':')
        add_service = component not in components and f'{APP}/{APP}.AssistService' not in components
        if add_service or enabled != '1':
            cleanup.callback(self.restore_setting, 'accessibility_enabled', enabled)
        if add_service:
            cleanup.callback(self.restore_setting, 'enabled_accessibility_services', services)
            self.shell(*settings, 'put', 'secure', 'enabled_accessibility_services', ':'.join((*components, component)))
        if enabled != '1':
            self.shell(*settings, 'put', 'secure', 'accessibility_enabled', '1')

    def restore_setting(self, key, prior):
        settings = ('settings', '--user', '0')
        if prior == 'null':
            self.shell(*settings, 'delete', 'secure', key)
        else:
            self.shell(*settings, 'put', 'secure', key, prior)
        require(self.shell(*settings, 'get', 'secure', key) == prior, f'{key} did not restore')

    def start(self, component, *intent):
        result = self.shell('am', 'start', '-W', '--user', '0', '-n', component, *intent)
        require('Status: ok' in result or 'Warning: Activity not started' in result,
                'Could not start the smoke test activity')

    def probe(self, field, enabled=None):
        self.start(f'{APP}/.MainActivity')
        options = ('-e', 'want', str(enabled).lower()) if enabled is not None else ()
        output = self.shell('am', 'instrument', '-w', '-r', '--user', '0', '-e', 'field', field,
                            *options, f'{PROBE}/.UiProbe')
        observed = re.search(r'^INSTRUMENTATION_RESULT: observation=(\S+)$', output, re.MULTILINE)
        if observed is None:
            error = re.search(r'^INSTRUMENTATION_RESULT: error=(.+)$', output, re.MULTILINE)
            if error and error[1] == 'HelpOlder is not the foreground window':
                raise Unsupported('Android did not expose HelpOlder in the foreground; unlock the AVD and dismiss overlays')
            raise SmokeError(f'UI probe could not observe {field}: {error[1] if error else "no result"}')
        return base64.b64decode(observed[1], validate=True).decode('utf-8')

    def status(self, field):
        prefix = {'call': '通话：', 'phone': '普通电话：', 'media': '媒体：'}[field]
        return next((line[len(prefix):] for line in self.probe('status').splitlines()
                     if line.startswith(prefix)), '')

    def temporary_toggles(self, cleanup, **wanted):
        require('有待恢复的通话音量' not in self.probe('status'), 'HelpOlder has pending voice-volume recovery')
        for key, enabled in wanted.items():
            old = self.probe(key) == 'true'
            if old != enabled:
                cleanup.callback(self.restore_toggle, key, old)
                self.probe(key, enabled)

    def restore_toggle(self, key, enabled):
        try:
            self.probe(key, enabled)
        except SmokeError as error:
            raise SmokeError(f'Could not restore prior HelpOlder {key} switch: {error}') from error

    def install_fixture(self, cleanup, apk, package):
        packages = self.shell('pm', 'list', 'packages', '-u', '--user', 'all', package)
        require(all(line.startswith('package:') for line in packages.splitlines()), 'Unable to check for package collision')
        if f'package:{package}' in packages.splitlines():
            raise Unsupported(f'{package} is already present; existing package was preserved')
        # Package Manager defaults to replacement even without -r; require -R.
        install = self.run('install', '-R', '--user', '0', apk, timeout=45)
        require('Success' in install.splitlines(), 'Package Manager did not confirm fixture install')
        cleanup.callback(self.uninstall_fixture, package)

    def uninstall_fixture(self, package):
        output = self.run('uninstall', package)
        require('Success' in output.splitlines(), f'Package Manager did not remove smoke fixture {package}')


def cancel_own_call(device):
    if any(device.call_states()):
        device.shell('input', 'keyevent', 'KEYCODE_ENDCALL')
    if any(re.search(rf'\b{NUMBER}\b', line) for line in device.gsm('list')):
        device.gsm('cancel', NUMBER)
    until(lambda: any(NUMBER in line for line in device.gsm('list')), lambda present: not present,
          'Emulated call still present after hangup')
    until(device.call_states, lambda states: states and not any(states), 'Android call state did not return to idle')


def call_smoke(device):
    device.require_idle()
    with ExitStack() as cleanup:
        # Isolate the speaker path from stream-volume adjustment.
        device.temporary_toggles(cleanup, louder=False, speaker=True)
        until(lambda: device.status('phone'), lambda value: value == '已监听电话状态',
              'HelpOlder did not report an active phone-state listener')
        until(lambda: device.status('call'), lambda value: value == CALL_WAIT,
              'HelpOlder was not initially waiting for calls')
        cleanup.callback(cancel_own_call, device)
        device.gsm('call', NUMBER)
        until(device.call_states, lambda states: 1 in states, 'Android did not report ringing')
        answered = device.shell('am', 'instrument', '-w', '-r', '-e', 'field', 'answer', f'{PROBE}/.UiProbe')
        require('INSTRUMENTATION_CODE: -1' in answered, 'Guest failed to answer the synthetic incoming call')
        until(device.call_states, lambda states: 2 in states, 'Android did not report off-hook')
        active = until(lambda: device.status('call'), lambda value: value.startswith('通话中'),
                       'HelpOlder did not enter active call audio state')
        cancel_own_call(device)
        until(lambda: device.status('call'), lambda value: value == CALL_WAIT,
              'HelpOlder did not return to its waiting state')
    print(f'PASS call: ringing → off-hook ({active}) → console empty, telephony idle, app waiting')


def build_fixture(sdk, source, output):
    build = runpy.run_path(str(ROOT / 'build.py'))['build']
    return build(sdk, source=HERE / source, output=output / f'calls-{source}.apk')


def player_status(device, token):
    result = device.shell('run-as', PLAYER, 'cat', 'files/smoke-result', missing=True)
    return result[len(token) + 1:] if result.startswith(token + ' ') else ''


def player_action(device, action):
    token = uuid.uuid4().hex
    device.start(f'{PLAYER}/.SmokePlayer', '-a', f'{PLAYER}.smoke.{action}', '--es', 'token', token)
    result = until(lambda: player_status(device, token), bool, f'Player did not report {action}')
    require(not result.startswith('ERROR '), f'Synthetic player failed: {result}')
    return result


def native_effect(device, session):
    dump = device.shell('dumpsys', 'media.audio_flinger')
    recognized = False
    for section in re.split(r'^\s*Effect ID \d+:\s*$', dump, flags=re.MULTILINE)[1:]:
        row = EFFECT_ROW.search(section)
        if row is not None:
            recognized = True
            if int(row[1]) == session and re.search(rf'^\s*- TYPE: {EFFECT_TYPE}\s*$', section, re.MULTILINE | re.IGNORECASE):
                return 'enabled' if row.groups()[1:] == ('y', 'n') else 'disabled or suspended'
    return 'absent' if recognized else 'no recognized effect rows'


def media_smoke(device, sdk):
    device.require_idle()
    with TemporaryDirectory(prefix='.player-', dir=HERE) as work, ExitStack() as cleanup:
        apk = build_fixture(sdk, 'player', Path(work))
        device.temporary_toggles(cleanup, media=True)
        until(lambda: device.status('media'), lambda value: value == MEDIA_WAIT,
              'HelpOlder did not enter media waiting state')
        device.install_fixture(cleanup, apk, PLAYER)
        with ExitStack() as playback:
            playback.callback(player_action, device, 'CLOSE')
            result = player_action(device, 'OPEN')
            session = re.fullmatch(r'PLAYING ([1-9][0-9]*)', result)
            require(session, f'Fixture did not establish a playing nonzero session: {result!r}')
            session = int(session[1])
            active = until(lambda: device.status('media'),
                           lambda value: '会话数 ' in value or value in MEDIA_FAILURES,
                           'HelpOlder did not acknowledge the real media broadcast')
            if active in MEDIA_FAILURES:
                raise Unsupported(f'HelpOlder reported {active} for live AudioTrack session {session}')
            try:
                until(lambda: native_effect(device, session), lambda value: value == 'enabled',
                      f'AudioFlinger did not confirm an enabled media effect on session {session}', timeout=8)
            except SmokeError as error:
                if native_effect(device, session) == 'no recognized effect rows':
                    raise Unsupported(f'{error}; this AVD does not expose a recognized native effect dump') from error
                raise
        until(lambda: device.status('media'), lambda value: value == MEDIA_WAIT,
              'HelpOlder did not return to waiting after the player closed its session')
        until(lambda: native_effect(device, session), lambda value: value in {'absent', 'no recognized effect rows'},
              'AudioFlinger still lists the fixture media effect after close')
    print(f'PASS media: playing session {session}, enabled media effect in AudioFlinger, released on close')


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--serial', required=True, help='explicit QEMU Android emulator serial from adb devices')
    parser.add_argument('--adb', default='adb', help='ADB executable path')
    parser.add_argument('--sdk', type=Path, help='SDK root for build.py and the fixture APKs')
    parser.add_argument('--phase', choices=('both', 'call', 'media'), default='both')
    args = parser.parse_args()
    phases = ('call', 'media') if args.phase == 'both' else (args.phase,)
    exit_code = 0
    try:
        device = Device(args.adb, args.serial)
        device.guard()
        with TemporaryDirectory(prefix='.probe-', dir=HERE) as work, ExitStack() as cleanup:
            apk = build_fixture(args.sdk, 'probe', Path(work))
            device.install_fixture(cleanup, apk, PROBE)
            device.prepare_app(cleanup, 'call' in phases)
            for phase in phases:
                try:
                    if phase == 'call':
                        call_smoke(device)
                    else:
                        media_smoke(device, args.sdk)
                except Unsupported as error:
                    print(f'UNSUPPORTED {phase}: {error}', file=sys.stderr)
                    if exit_code == 0:
                        exit_code = 2
                except (SmokeError, OSError, ValueError, subprocess.CalledProcessError) as error:
                    print(f'FAIL {phase}: {error}', file=sys.stderr)
                    exit_code = 1
    except (SmokeError, OSError, ValueError, subprocess.CalledProcessError) as error:
        print(f'FAIL: {error}', file=sys.stderr)
        exit_code = 1
    return exit_code


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    sys.stderr.reconfigure(encoding='utf-8')
    sys.exit(main())
