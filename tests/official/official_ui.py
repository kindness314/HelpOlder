import re
import secrets
import time
import xml.etree.ElementTree as ET

from device import Emulator, FAMILY, MEDIA, artifact_dir, parser


def foreground(device):
    activities = device.shell('dumpsys', 'activity', 'activities')
    match = re.search(r'(?:topResumedActivity|mResumedActivity)\s*[:=][^\n]*?\bu\d+\s+([\w.]+)/', activities)
    return match[1] if match else None


def launch(device, package):
    if package not in (FAMILY, *MEDIA):
        raise ValueError('Unsupported official package')
    device.shell('am', 'start', '-W', '-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.LAUNCHER', '-p', package)
    time.sleep(1)
    if foreground(device) != package:
        raise RuntimeError('Selected app did not reach the foreground')


def hierarchy(device, package):
    if foreground(device) != package:
        raise RuntimeError('Expected official app is not in foreground')
    remote = '/data/local/tmp/helpolder-' + secrets.token_hex(12) + '.xml'
    try:
        device.shell('uiautomator', 'dump', remote)
        tree = ET.fromstring(device.raw('exec-out', 'cat', remote))
    finally:
        device.shell('rm', '-f', remote)
    if not any(node.get('package') == package for node in tree.iter('node')):
        raise RuntimeError('Hierarchy does not contain the selected app')
    return tree


def capture(device, package, output):
    tree = hierarchy(device, package)
    ET.ElementTree(tree).write(output / 'ui.xml', encoding='utf-8', xml_declaration=True)
    if foreground(device) != package:
        raise RuntimeError('Foreground changed before screenshot')
    (output / 'screen.png').write_bytes(device.raw('exec-out', 'screencap', '-p'))


def main():
    cli = parser('Capture official-app UI XML and a screenshot in private local output.')
    cli.add_argument('package', choices=(FAMILY, *MEDIA))
    cli.add_argument('--launch', action='store_true', help='open the selected app before capturing')
    args = cli.parse_args()
    device = Emulator(args.serial)
    if args.launch:
        launch(device, args.package)
    output = artifact_dir()
    capture(device, args.package, output)
    print('UI evidence:', output)


if __name__ == '__main__':
    main()
