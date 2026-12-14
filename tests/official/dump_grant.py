import secrets
import time

from device import Emulator, parser

PACKAGE = 'cn.helpolder.qa.linkprobe'


def observe(device, seconds):
    tag = 'Family' + secrets.token_hex(6)
    device.shell('am', 'start-foreground-service', '--user', 'current', '-n', PACKAGE + '/.Probe', '--es', 'tag', tag)
    try:
        deadline = time.monotonic() + seconds
        while True:
            rows = set(device.text('logcat', '-b', 'main', '-d', '-v', 'raw', tag + ':I', '*:S').splitlines())
            if {'FAILED', 'DISABLED'} & rows:
                raise RuntimeError('The probe reported an audio observation failure')
            if {'ATTACHED', 'DENIED'} & rows or time.monotonic() >= deadline:
                return rows & {'DENIED', 'ATTACHED', 'VISIBLE_ROWS', 'NO_VISIBLE_ROWS', 'GRANTED', 'UNGRANTED'}
            time.sleep(0.5)
    finally:
        device.shell('am', 'force-stop', '--user', 'current', PACKAGE)


def main():
    cli = parser('Compare app-side audio visibility before and after one DUMP grant. Play media in an official target app to test gain attachment.')
    cli.add_argument('--seconds', type=int, choices=range(2, 121), metavar='2-120', default=8)
    cli.add_argument('--require-attachment', action='store_true')
    args = cli.parse_args()
    device = Emulator(args.serial)
    with device.fixture('linkprobe', PACKAGE):
        before = observe(device, args.seconds)
        print('Before grant:', ', '.join(sorted(before)) or 'no observation')
        if 'UNGRANTED' not in before or not before.intersection({'DENIED', 'NO_VISIBLE_ROWS', 'VISIBLE_ROWS'}):
            raise RuntimeError('Expected a restricted baseline before granting DUMP')
        device.shell('pm', 'grant', '--user', 'current', PACKAGE, 'android.permission.DUMP')
        after = observe(device, args.seconds)
        print('After grant:', ', '.join(sorted(after)) or 'no observation')
        if 'GRANTED' not in after or 'DENIED' in after or not after.intersection({'ATTACHED', 'VISIBLE_ROWS', 'NO_VISIBLE_ROWS'}) or (args.require_attachment and 'ATTACHED' not in after):
            raise RuntimeError('The requested post-grant observation was unsuccessful')


if __name__ == '__main__':
    main()
