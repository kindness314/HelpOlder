"""Standalone builder regressions. Run python test_build.py."""
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import build


class BuilderTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(dir=build.ROOT)
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.cache = self.root / 'cache'
        self.cache.mkdir()
        self.private = self.root / 'private'
        self.addCleanup(patch.stopall)
        patch.object(build, 'CACHE', self.cache).start()
        patch.object(build, 'PRIVATE', self.private, create=True).start()

    def test_repairs_partial_download_and_extraction(self):
        origin = self.root / 'sdk.zip'
        with zipfile.ZipFile(origin, 'w') as archive:
            archive.writestr('android-35/android.jar', b'complete jar')
        checksum = hashlib.sha1(origin.read_bytes()).hexdigest()
        archive = self.cache / 'downloads' / 'sdk.zip'
        archive.parent.mkdir()
        archive.write_bytes(b'partial download')
        dest = self.cache / 'platform/android-35'
        dest.mkdir(parents=True)
        with patch('urllib.request.urlretrieve', side_effect=lambda url, path: shutil.copyfile(origin, path)):
            build.component('platform/android-35', 'sdk.zip', checksum)
        jar = dest / 'android.jar'
        self.assertEqual(jar.read_bytes(), b'complete jar')
        jar.unlink()
        build.component('platform/android-35', 'sdk.zip', checksum)
        self.assertEqual(jar.read_bytes(), b'complete jar')

    def test_adopts_verified_live_sdk_without_replacing_binaries(self):
        sdk = self.cache / 'sdk'
        sdk.mkdir()
        origin = sdk / 'tools.zip'
        with zipfile.ZipFile(origin, 'w') as archive:
            archive.writestr('upstream/tool.exe', b'tool contents')
        dest = sdk / 'installed'
        dest.mkdir()
        binary = dest / 'tool.exe'
        binary.write_bytes(b'tool contents')
        inode = binary.stat().st_ino
        options = dict(cache=sdk, downloads=sdk, algorithm='sha256', archive_root='upstream',
                       required=('tool.exe',), url='https://example.invalid/tools.zip')
        checksum = hashlib.sha256(origin.read_bytes()).hexdigest()
        self.assertEqual(build.component('installed', 'tools.zip', checksum, **options), dest)
        self.assertEqual(binary.stat().st_ino, inode)
        binary.unlink()
        build.component('installed', 'tools.zip', checksum, **options)
        self.assertEqual(binary.read_bytes(), b'tool contents')

    def test_interrupted_download_recovers_across_parallel_processes(self):
        origin = self.root / 'origin.zip'
        with zipfile.ZipFile(origin, 'w') as archive:
            archive.writestr('android-35/android.jar', b'complete jar')
        checksum = hashlib.sha1(origin.read_bytes()).hexdigest()

        def interrupt(url, path):
            Path(path).write_bytes(b'truncated')
            raise ConnectionError('interrupted')

        with patch('urllib.request.urlretrieve', side_effect=interrupt):
            with self.assertRaises(ConnectionError):
                build.component('platform/android-35', 'sdk.zip', checksum)
        self.assertFalse((self.cache / 'downloads/sdk.zip').exists())
        code = '''
import build, shutil, sys
from pathlib import Path
build.CACHE = Path(sys.argv[1])
def download(url, path):
    # A second download means the cache lock failed to serialize publication.
    (build.CACHE / 'download-started').touch(exist_ok=False)
    shutil.copyfile(sys.argv[2], path)
build.urllib.request.urlretrieve = download
dest = build.component('platform/android-35', 'sdk.zip', sys.argv[3])
assert (dest / 'android.jar').read_bytes() == b'complete jar'
'''
        workers = [subprocess.Popen([sys.executable, '-c', code, self.cache, origin, checksum],
                                    cwd=build.ROOT) for _ in range(2)]
        self.assertEqual([worker.wait() for worker in workers], [0, 0])

    def test_release_never_creates_or_substitutes_a_signing_identity(self):
        with self.assertRaises(FileNotFoundError):
            build.release_pair()
        self.assertFalse(self.private.exists())
        key, password = build.signing_pair()
        with self.assertRaisesRegex(RuntimeError, 'certificate'):
            build.release_pair()
        self.assertTrue(key.is_file() and password.is_file())

    def test_partial_legacy_identity_is_preserved(self):
        key = self.cache / 'debug.jks'
        key.write_bytes(b'original')
        with self.assertRaises(RuntimeError):
            build.signing_pair()
        self.assertEqual(key.read_bytes(), b'original')
        self.assertFalse((self.private / 'signing').exists())

    def test_concurrent_first_use_and_migration_collision(self):
        code = ('import build; from pathlib import Path; import sys; '
                'build.CACHE=Path(sys.argv[1]); build.PRIVATE=Path(sys.argv[2]); '
                'build.signing_pair()')
        workers = [subprocess.Popen([sys.executable, '-c', code, self.cache, self.private], cwd=build.ROOT)
                   for _ in range(2)]
        self.assertEqual([worker.wait() for worker in workers], [0, 0])
        pair = build.signing_pair()
        original = [p.read_bytes() for p in pair]
        for path in pair:
            path.rename(self.cache / path.name)
        pair[0].parent.rmdir()
        migrated = build.signing_pair()
        self.assertTrue(all(p.read_bytes() == data for p, data in zip(migrated, original)))
        self.assertFalse(any((self.cache / p.name).exists() for p in pair))
        conflict = self.cache / pair[0].name
        conflict.write_bytes(b'other')
        with self.assertRaises(RuntimeError):
            build.signing_pair()
        self.assertEqual(conflict.read_bytes(), b'other')
        self.assertTrue(all(p.read_bytes() == data for p, data in zip(pair, original)))


if __name__ == '__main__':
    unittest.main()
