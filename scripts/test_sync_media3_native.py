import hashlib
import json
import pathlib
import subprocess
import tempfile
import unittest

import sync_media3_native as native


class LockedSourceTests(unittest.TestCase):
    """A small repository stands in for a source the native build has checked out and patched."""

    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.recipe = pathlib.Path(work.name) / 'recipe'
        self.source = pathlib.Path(work.name) / 'source'
        self.recipe.mkdir()
        self.source.mkdir()
        self.git('init', '-q')
        self.git('config', 'core.autocrlf', 'false')
        self.write('reader.c', 'int retries = 5;\n')
        self.write('meson.build', "iconv = dependency('iconv')\n")
        self.git('add', '-A')
        self.git('-c', 'user.name=test', '-c', 'user.email=test@example.invalid', 'commit', '-q', '-m', 'first')
        self.commit = self.git('rev-parse', 'HEAD').strip()

    def git(self, *parts):
        return subprocess.run(['git', '-C', str(self.source), *parts], check=True, capture_output=True, text=True).stdout

    def write(self, name, text):
        (self.source / name).write_bytes(text.encode())

    def patched(self):
        """The source as prepare.py leaves it: the commit, and the patch's changes in the files only."""
        self.write('reader.c', 'int retries = 0;\n')
        self.write('added.c', 'int added;\n')
        self.git('add', '-A')
        patch = self.git('diff', '--cached', '--binary').encode()
        self.git('reset', '-q')
        (self.recipe / 'mpv.patch').write_bytes(patch)
        return {'commit': self.commit, 'patchSha256': hashlib.sha256(patch).hexdigest()}

    def found(self, spec, name='mpv'):
        return native.locked_source(self.source, name, spec, self.recipe)

    def test_a_source_at_its_commit_is_taken_down(self):
        self.assertEqual(self.found({'commit': self.commit}), {'commit': self.commit, 'patchSha256': None, 'trackedDirty': False})

    def test_a_source_with_its_patch_is_taken_down_with_it(self):
        spec = self.patched()
        self.assertEqual(self.found(spec), {'commit': self.commit, 'patchSha256': spec['patchSha256'], 'trackedDirty': True})

    def test_another_commit_stops_the_import(self):
        with self.assertRaisesRegex(AssertionError, 'the lock names 00000000'):
            self.found({'commit': '0' * 40})

    def test_a_patch_the_source_does_not_have_stops_the_import(self):
        spec = self.patched()
        self.write('reader.c', 'int retries = 5;\n')
        (self.source / 'added.c').unlink()
        with self.assertRaisesRegex(AssertionError, 'added.c, reader.c'):
            self.found(spec)

    def test_a_patch_the_lock_does_not_name_stops_the_import(self):
        self.patched()
        with self.assertRaisesRegex(AssertionError, 'not the commit and patch of the lock: reader.c'):
            self.found({'commit': self.commit})
        with self.assertRaisesRegex(AssertionError, 'mpv.patch is not the one the lock names'):
            self.found({'commit': self.commit, 'patchSha256': '0' * 64})

    def test_a_change_by_hand_stops_the_import_but_not_what_the_build_writes(self):
        spec = self.patched()
        self.write('meson.build', "iconv = declare_dependency(link_args: ['libiconv.a'])\n")
        self.write('object.o', 'what a build leaves behind')
        self.assertEqual(self.found(spec)['patchSha256'], spec['patchSha256'])
        self.write('reader.c', 'int retries = 0; // tried by hand\n')
        with self.assertRaisesRegex(AssertionError, 'reader.c'):
            self.found(spec)
        (self.recipe / 'mpv.patch').rename(self.recipe / 'dav1d.patch')
        self.write('reader.c', 'int retries = 0;\n')
        with self.assertRaisesRegex(AssertionError, 'meson.build'):
            self.found(spec, 'dav1d')


class LockTests(unittest.TestCase):
    def test_every_patch_of_the_lock_is_there_and_every_patch_is_in_the_lock(self):
        sources = json.loads((native.RECIPE / 'sources.lock.json').read_text(encoding='utf-8'))['sources']
        self.assertEqual({name: spec['patchSha256'] for name, spec in sources.items() if 'patchSha256' in spec},
                         {path.stem: native.digest(path) for path in native.RECIPE.glob('*.patch')})


if __name__ == '__main__':
    unittest.main()
