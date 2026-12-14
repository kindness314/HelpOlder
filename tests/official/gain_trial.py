import time

from device import Emulator, MEDIA, artifact_dir, parser, playback

PACKAGE = 'cn.helpolder.qa.gaintrial'


def main():
    cli = parser('Apply 300 mB to a currently playing official media session and capture mixer evidence.')
    cli.add_argument('package', choices=MEDIA)
    cli.add_argument('--seconds', type=int, choices=range(1, 121), metavar='1-120', default=28)
    args = cli.parse_args()
    device = Emulator(args.serial)
    uid = device.uid(args.package)
    with device.fixture('gainprobe', PACKAGE):
        deadline = time.monotonic() + args.seconds
        while not (session := playback(device, uid)):
            if time.monotonic() >= deadline:
                raise RuntimeError('No active media playback for the selected official app')
            time.sleep(1)
        broadcast = ('am', 'broadcast', '--user', 'current', '--include-stopped-packages', '-n', PACKAGE + '/.Trial', '--ei', 'session')
        try:
            if 'data="APPLIED"' not in device.shell(*broadcast, session):
                raise RuntimeError('The gain receiver could not enable 300 mB')
            mixer = device.shell('dumpsys', 'media.audio_flinger')
            output = artifact_dir() / 'mixer.txt'
            output.write_text(mixer, encoding='utf8')
            print('Receiver verified 300 mB. Mixer snapshot:', output)
        finally:
            device.shell(*broadcast, '0')


if __name__ == '__main__':
    main()
