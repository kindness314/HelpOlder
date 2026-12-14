import re
import shlex
import time
from contextlib import ExitStack

from device import Emulator, FAMILY, MEDIA, artifact_dir, parser, playback
from official_ui import capture, foreground, hierarchy, launch

LABELS = ('自动跳过支持应用的开屏广告', '媒体声音辅助')
SERVICE = FAMILY + '/' + FAMILY + '.AssistService'


def switch(device, label):
    nodes = [node for node in hierarchy(device, FAMILY).iter('node') if node.get('package') == FAMILY and node.get('class') == 'android.widget.Switch' and node.get('text') == label]
    if len(nodes) != 1 or nodes[0].get('checked') not in ('true', 'false'):
        raise RuntimeError('Could not identify the requested helper switch')
    return nodes[0]


def set_switch(device, label, value):
    if foreground(device) != FAMILY:
        launch(device, FAMILY)
    node = switch(device, label)
    if node.get('checked') == value:
        return
    match = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds', ''))
    if not match or foreground(device) != FAMILY:
        raise RuntimeError('Helper switch unavailable')
    x, y, right, bottom = map(int, match.groups())
    device.shell('input', 'tap', str((x + right) // 2), str((y + bottom) // 2))
    if switch(device, label).get('checked') != value:
        raise RuntimeError('Helper switch did not reach its requested state')


def secure(device, key, value):
    if value == 'null':
        device.shell('settings', '--user', 'current', 'delete', 'secure', key)
    else:
        device.shell('settings', '--user', 'current', 'put', 'secure', key, shlex.quote(value))


def assist(device, cleanup):
    launch(device, FAMILY)
    for label in LABELS:
        if switch(device, label).get('checked') == 'false':
            cleanup.callback(set_switch, device, label, 'false')
            set_switch(device, label, 'true')
    enabled = 'enabled_accessibility_services'
    active = 'accessibility_enabled'
    previous = {key: device.shell('settings', '--user', 'current', 'get', 'secure', key) for key in (enabled, active)}
    services = [] if previous[enabled] in ('', 'null') else previous[enabled].split(':')
    if SERVICE not in services and FAMILY + '/.AssistService' not in services:
        cleanup.callback(secure, device, active, previous[active])
        cleanup.callback(secure, device, enabled, previous[enabled])
        secure(device, enabled, ':'.join([*services, SERVICE]))
    if previous[active] != '1':
        if SERVICE in services or FAMILY + '/.AssistService' in services:
            cleanup.callback(secure, device, active, previous[active])
        secure(device, active, '1')


def main():
    cli = parser('Observe official-app startup UI, playback and native mixer state.')
    cli.add_argument('package', choices=MEDIA)
    cli.add_argument('--assist', action='store_true', help='temporarily enable and restore the family ad and media assistance switches and service')
    cli.add_argument('--seconds', type=int, choices=range(121), metavar='0-120', default=8)
    args = cli.parse_args()
    device = Emulator(args.serial)
    uid = device.uid(args.package)
    with ExitStack() as cleanup:
        if args.assist:
            assist(device, cleanup)
        launch(device, args.package)
        time.sleep(args.seconds)
        output = artifact_dir()
        capture(device, args.package, output)
        mixer = device.shell('dumpsys', 'media.audio_flinger')
        (output / 'mixer.txt').write_text(mixer, encoding='utf8')
        print('Target media playing:', playback(device, uid) is not None)
        print('Mixer lists LoudnessEnhancer:', 'fe3199be-aed0-413f-87bb-11260eb63cf1' in mixer.lower())
        print('Observation evidence:', output)


if __name__ == '__main__':
    main()
