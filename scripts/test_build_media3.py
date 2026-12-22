import contextlib
import hashlib
import io
import json
import pathlib
import re
import tempfile
import unittest
from unittest import mock
import xml.etree.ElementTree as ElementTree

import build_media3

ROOT = pathlib.Path(__file__).resolve().parents[1]
MAVEN = {'m': 'http://maven.apache.org/POM/4.0.0'}
CATALOG = '[versions]\nreleaseVersion = "1.11.1"\n'
LOCK = {'files': {'libraries/common/Format.java': 'ignored', 'libraries/gone/Missing.java': 'ignored'}}
# What tree() below holds: the two locks a release is checked against.
SOURCES = {'files': {'libraries/common/Format.java': hashlib.sha256(b'class Format {}').hexdigest()}}
NATIVES = {'sources': {'ffmpeg': {'commit': 'a' * 40, 'patchSha256': 'c' * 64}, 'dav1d': {'commit': 'b' * 40}}}
IMPORTED = ('manifest.kind=decoder-ffmpeg-consumer\n'
            f"ffmpeg.commit={'a' * 40}\nffmpeg.patch.sha256={'c' * 64}\n"
            f"dav1d.commit={'b' * 40}\ndav1d.patch.sha256=none\n")


def tree(root, native=True):
    """A stand-in for a prepared Media3 directory."""
    media3 = pathlib.Path(root) / 'media'
    (media3 / 'gradle').mkdir(parents=True)
    (media3 / 'gradle/libs.versions.toml').write_text(CATALOG, encoding='utf-8')
    (media3 / 'libraries/common').mkdir(parents=True)
    (media3 / 'libraries/common/Format.java').write_text('class Format {}', encoding='utf-8')
    manifest = media3 / build_media3.NATIVE_MANIFEST
    manifest.parent.mkdir(parents=True)
    if native:
        manifest.write_text(IMPORTED, encoding='utf-8')
        library = media3 / 'libraries/mpvplayer/src/main/jniLibs/arm64-v8a/libmpv.so'
        library.parent.mkdir(parents=True)
        library.write_bytes(b'mpv')
    else:
        manifest.write_text('manifest.kind=ci-stub\nandroid.ndk.version=30.0.16248370\n', encoding='utf-8')
    return media3


def packed(root, descriptions):
    folder = pathlib.Path(root) / 'packed'
    folder.mkdir()
    for module, text in descriptions.items():
        (folder / f'{module}.txt').write_text(text, encoding='utf-8')
        (folder / f'{module}.aar').write_bytes(module.encode())
    (folder / 'modules.txt').write_text('\n'.join(descriptions) + '\n', encoding='utf-8')
    return folder


class DescriptionTests(unittest.TestCase):
    def test_modules_are_named_as_media3_publishes_them(self):
        self.assertEqual(build_media3.artifact_id('lib-exoplayer-hls'), 'media3-exoplayer-hls')
        with self.assertRaises(build_media3.BuildError):
            build_media3.artifact_id('test-utils')

    def test_a_description_becomes_dependencies(self):
        text = ('api project :lib-common\nruntime project :lib-exoplayer\n'
                'api module com.google.guava:guava:33.3.1-android -com.google.code.findbugs:jsr305 -org.checkerframework:*\n'
                'runtime module org.brotli:dec:0.1.2\n')
        self.assertEqual(build_media3.parse_description(text), [
            ('androidx.media3', 'media3-common', None, 'compile', []),
            ('androidx.media3', 'media3-exoplayer', None, 'runtime', []),
            ('com.google.guava', 'guava', '33.3.1-android', 'compile',
             [('com.google.code.findbugs', 'jsr305'), ('org.checkerframework', '*')]),
            ('org.brotli', 'dec', '0.1.2', 'runtime', [])])

    def test_a_line_that_is_not_understood_stops_the_build(self):
        for line in ('compile module a:b:1', 'api module a:b', 'api module a:b:1 c:d', 'api module a:b:1 -c', 'api'):
            with self.assertRaises(build_media3.BuildError, msg=line):
                build_media3.parse_description(line)

    def test_the_pom_carries_scope_version_and_exclusions(self):
        dependencies = build_media3.parse_description(
            'api project :lib-common\nruntime module com.google.guava:guava:33.3.1-android -org.checkerframework:checker-qual\n')
        project = ElementTree.fromstring(build_media3.pom('media3-ui', '1.11.1-ysc', dependencies))
        self.assertEqual(project.findtext('m:packaging', namespaces=MAVEN), 'aar')
        found = [[item.findtext(f'm:{name}', namespaces=MAVEN) for name in ('groupId', 'artifactId', 'version', 'scope')]
                 for item in project.iterfind('m:dependencies/m:dependency', MAVEN)]
        self.assertEqual(found, [['androidx.media3', 'media3-common', '1.11.1-ysc', 'compile'],
                                 ['com.google.guava', 'guava', '33.3.1-android', 'runtime']])
        excluded = project.find('m:dependencies/m:dependency[2]/m:exclusions/m:exclusion', MAVEN)
        self.assertEqual(excluded.findtext('m:artifactId', namespaces=MAVEN), 'checker-qual')


class RepositoryTests(unittest.TestCase):
    def setUp(self):
        self.modules = build_media3.MODULES
        build_media3.MODULES = ['lib-ui']
        self.addCleanup(setattr, build_media3, 'MODULES', self.modules)

    def test_packed_modules_are_laid_out_as_a_maven_repository(self):
        with tempfile.TemporaryDirectory() as work:
            source = packed(work, {'lib-ui': 'api project :lib-common\n', 'lib-common': ''})
            repo = pathlib.Path(work) / 'repo'
            names = build_media3.assemble(source, repo, {'version': '1.11.1-ysc'})
            self.assertEqual(names, ['media3-common', 'media3-ui'])
            folder = repo / 'androidx/media3/media3-ui/1.11.1-ysc'
            self.assertEqual((folder / 'media3-ui-1.11.1-ysc.aar').read_bytes(), b'lib-ui')
            self.assertIn('<artifactId>media3-common</artifactId>', (folder / 'media3-ui-1.11.1-ysc.pom').read_text())
            self.assertEqual(build_media3.read_marker(repo), {'version': '1.11.1-ysc', 'packages': names})

    def test_a_wanted_module_that_was_not_packed_stops_the_build(self):
        with tempfile.TemporaryDirectory() as work:
            with self.assertRaises(build_media3.BuildError):
                build_media3.assemble(packed(work, {'lib-common': ''}), pathlib.Path(work) / 'repo', {'version': '1'})

    def test_a_dependency_that_was_not_packed_stops_the_build(self):
        with tempfile.TemporaryDirectory() as work:
            with self.assertRaises(build_media3.BuildError):
                build_media3.assemble(packed(work, {'lib-ui': 'api project :lib-common\n'}), pathlib.Path(work) / 'repo',
                                      {'version': '1'})


class FreshnessTests(unittest.TestCase):
    def state(self, media3):
        return {'version': build_media3.release_version(media3), 'sourceSha256': build_media3.source_state(media3, LOCK),
                'recipeSha256': 'recipe', 'modules': ['lib-ui'], 'native': build_media3.native_state(media3)}

    def test_the_tree_is_found_as_given_then_environment_then_local_properties(self):
        # resolve(): on Windows a path without a drive gets the current one, as locations() gives it.
        root = pathlib.Path('/project').resolve()
        at = lambda *paths: tuple(pathlib.Path(path).resolve() for path in paths)
        local = {'media3.dir': '/local/media', 'media3.repo': 'local-repo'}
        self.assertEqual(build_media3.locations(environ={}, local={}, root=root),
                         (root / '.dependencies/media', root / '.dependencies/media3-repo'))
        self.assertEqual(build_media3.locations(environ={}, local=local, root=root), at('/local/media', root / 'local-repo'))
        environ = {'MEDIA3_DIR': '/env/media', 'MEDIA3_REPO': '/env/repo'}
        self.assertEqual(build_media3.locations(environ=environ, local=local, root=root), at('/env/media', '/env/repo'))
        self.assertEqual(build_media3.locations('/given/media', '', environ, local, root), at('/given/media', '/env/repo'))

    def test_a_repository_built_from_this_tree_is_fresh(self):
        with tempfile.TemporaryDirectory() as work:
            media3 = tree(work)
            built = json.loads(json.dumps(self.state(media3)))
            self.assertEqual(build_media3.stale_reasons(built, self.state(media3), '1.11.1-ysc'), [])
            self.assertEqual(len(build_media3.stale_reasons(None, self.state(media3), '1.11.1-ysc')), 1)

    def test_each_change_after_the_build_is_named(self):
        with tempfile.TemporaryDirectory() as work:
            media3 = tree(work)
            built = self.state(media3)
            self.assertIn('1.12.0-ysc', build_media3.stale_reasons(built, built, '1.12.0-ysc')[0])
            (media3 / 'libraries/common/Format.java').write_text('class Format { int id; }', encoding='utf-8')
            self.assertEqual(build_media3.stale_reasons(built, self.state(media3), '1.11.1-ysc'), ['Media3 源码变了'])
            built = self.state(media3)
            (media3 / 'libraries/mpvplayer/src/main/jniLibs/arm64-v8a/libmpv.so').write_bytes(b'newer mpv')
            self.assertIn('原生库变了', build_media3.stale_reasons(built, self.state(media3), '1.11.1-ysc')[0])
            self.assertIn('打包方式变了', build_media3.stale_reasons(built, dict(built, recipeSha256='other'), '1.11.1-ysc')[0])
            self.assertIn('打包方式变了', build_media3.stale_reasons(built, dict(built, modules=['lib-common']), '1.11.1-ysc')[0])

    def test_a_tree_without_native_libraries_says_so(self):
        with tempfile.TemporaryDirectory() as work:
            self.assertEqual(build_media3.native_state(tree(work, native=False)), {'kind': 'ci-stub', 'files': {}})
        with tempfile.TemporaryDirectory() as work:
            state = build_media3.native_state(tree(work))
            self.assertEqual(state['kind'], 'decoder-ffmpeg-consumer')
            self.assertEqual(list(state['files']), ['libraries/mpvplayer/src/main/jniLibs/arm64-v8a/libmpv.so'])

    def test_a_release_needs_fresh_packages_with_native_libraries(self):
        with tempfile.TemporaryDirectory() as work:
            repo = pathlib.Path(work) / 'repo'
            repo.mkdir()
            self.assertIn('不是准备好的 Media3 目录', build_media3.release_problems(pathlib.Path(work) / 'none', repo)[0])
            media3 = tree(work)
            self.assertIn('python scripts/build_media3.py', build_media3.release_problems(media3, repo, SOURCES, NATIVES)[0])
            (repo / build_media3.MARKER).write_text(json.dumps(build_media3.fingerprint(media3)), encoding='utf-8')
            self.assertEqual(build_media3.release_problems(media3, repo, SOURCES, NATIVES), [])
        with tempfile.TemporaryDirectory() as work:
            media3, repo = tree(work, native=False), pathlib.Path(work) / 'repo'
            repo.mkdir()
            (repo / build_media3.MARKER).write_text(json.dumps(build_media3.fingerprint(media3)), encoding='utf-8')
            problems = build_media3.release_problems(media3, repo, SOURCES, NATIVES)
            self.assertEqual(len(problems), 1)
            self.assertIn('没有导入原生库', problems[0])

    def released(self, native_lock=NATIVES, source_lock=SOURCES, manifest=None):
        """What stops a release whose packages were made from the tree as it is."""
        with tempfile.TemporaryDirectory() as work:
            media3, repo = tree(work), pathlib.Path(work) / 'repo'
            if manifest is not None:
                (media3 / build_media3.NATIVE_MANIFEST).write_text(manifest, encoding='utf-8')
            repo.mkdir()
            (repo / build_media3.MARKER).write_text(json.dumps(build_media3.fingerprint(media3)), encoding='utf-8')
            return build_media3.release_problems(media3, repo, source_lock, native_lock)

    def test_a_lock_changed_without_an_import_stops_a_release(self):
        # 2026-12-21: the lock named FFmpeg n9.0.3, the tree still held the library before, and every check passed.
        newer = {'sources': dict(NATIVES['sources'], ffmpeg={'commit': 'd' * 40, 'patchSha256': 'c' * 64})}
        problems = self.released(newer)
        self.assertEqual(len(problems), 1)
        self.assertIn('ffmpeg 锁定的是 dddddddd，目录里是 aaaaaaaa', problems[0])
        self.assertIn('scripts/sync_media3_native.py', problems[0])
        self.assertNotIn('dav1d', problems[0])

    def test_a_patch_changed_alone_stops_a_release(self):
        patched = {'sources': dict(NATIVES['sources'], ffmpeg={'commit': 'a' * 40, 'patchSha256': 'e' * 64})}
        self.assertIn('ffmpeg 的补丁和锁定的不同', self.released(patched)[0])
        first = {'sources': dict(NATIVES['sources'], dav1d={'commit': 'b' * 40, 'patchSha256': 'e' * 64})}
        self.assertIn('dav1d 的补丁和锁定的不同', self.released(first)[0])
        dropped = {'sources': dict(NATIVES['sources'], ffmpeg={'commit': 'a' * 40})}
        self.assertIn('ffmpeg 的补丁和锁定的不同', self.released(dropped)[0])

    def test_an_import_that_did_not_write_its_patches_down_stops_a_release(self):
        before = f"manifest.kind=decoder-ffmpeg-consumer\nffmpeg.commit={'a' * 40}\nffmpeg.source.dirty=true\n"
        problems = self.released(manifest=before)
        self.assertEqual(len(problems), 1)
        self.assertIn('（ffmpeg、dav1d 用的是哪个版本和补丁，导入时没有记下）', problems[0])

    def test_media3_source_other_than_the_locked_one_stops_a_release(self):
        changed = {'files': dict(SOURCES['files'], **{'libraries/common/Format.java': 'f' * 64, 'libraries/gone/New.java': 'f' * 64})}
        problems = self.released(source_lock=changed)
        self.assertEqual(len(problems), 1)
        self.assertIn('有 2 个源码文件', problems[0])
        self.assertIn('scripts/prepare_media.py', problems[0])

    def test_building_and_checking_only_mention_a_lock_that_differs(self):
        with tempfile.TemporaryDirectory() as work, mock.patch.object(build_media3, 'lock_problems', return_value=['ffmpeg 不一致']):
            media3, repo, said = tree(work), pathlib.Path(work) / 'repo', io.StringIO()
            repo.mkdir()
            (repo / build_media3.MARKER).write_text(json.dumps(build_media3.fingerprint(media3)), encoding='utf-8')
            with contextlib.redirect_stdout(said):
                build_media3.check(media3, repo)
            self.assertIn('一致', said.getvalue())
            self.assertIn('注意：ffmpeg 不一致', said.getvalue())


class ProjectTests(unittest.TestCase):
    def test_the_app_and_the_benchmark_ask_for_the_version_built_here(self):
        wanted = build_media3.wanted_version()
        self.assertTrue(wanted.endswith(build_media3.SUFFIX))
        benchmark = (ROOT / 'scripts/engine-benchmark/build.gradle').read_text(encoding='utf-8')
        self.assertEqual(set(re.findall(r"androidx\.media3:media3-[a-z-]+:([^']+)'", benchmark)), {wanted})

    def test_every_module_the_app_names_is_packed(self):
        catalog = (ROOT / 'gradle/libs.versions.toml').read_text(encoding='utf-8')
        named = set(re.findall(r'group = "androidx\.media3", name = "(media3-[a-z-]+)"', catalog))
        self.assertTrue(named)
        self.assertLessEqual(named, {build_media3.artifact_id(module) for module in build_media3.MODULES})

    def test_media3_is_built_by_its_own_wrapper_with_the_recipe(self):
        with tempfile.TemporaryDirectory() as work:
            media3 = pathlib.Path(work)
            with self.assertRaises(build_media3.BuildError):
                build_media3.gradle_command(media3, media3 / 'packed')
            for name in ('gradlew', 'gradlew.bat'):
                (media3 / name).write_text('', encoding='utf-8')
            command = build_media3.gradle_command(media3, media3 / 'packed')
            self.assertIn(str(build_media3.INIT_SCRIPT), command)
            self.assertIn('-Dysc.modules=' + ','.join(build_media3.MODULES), command)
            self.assertIn('yscMedia3Packages', command)


class WslTests(unittest.TestCase):
    TREE = '//wsl.localhost/Ubuntu-24.04/home/user/ysc/media3/tree'

    def test_a_tree_inside_wsl_is_recognised_however_windows_writes_it(self):
        self.assertEqual(build_media3.wsl_place(self.TREE), ('Ubuntu-24.04', '/home/user/ysc/media3/tree'))
        self.assertEqual(build_media3.wsl_place(self.TREE.replace('/', chr(92))), ('Ubuntu-24.04', '/home/user/ysc/media3/tree'))
        self.assertEqual(build_media3.wsl_place('//wsl$/Debian/srv'), ('Debian', '/srv'))
        self.assertEqual(build_media3.wsl_place('//wsl.localhost/Debian'), ('Debian', '/'))
        for elsewhere in ('E:/dependencies/media', '//server/share/media', '/home/user/media', '.dependencies/media'):
            self.assertIsNone(build_media3.wsl_place(elsewhere))

    def test_windows_paths_are_given_to_wsl_as_it_sees_them(self):
        self.assertEqual(build_media3.wsl_path(self.TREE), '/home/user/ysc/media3/tree')
        self.assertEqual(build_media3.wsl_path('E:/GitHubProject/repo'), '/mnt/e/GitHubProject/repo')
        self.assertEqual(build_media3.wsl_path('e:' + chr(92) + 'GitHubProject' + chr(92) + 'repo' + chr(92)), '/mnt/e/GitHubProject/repo')
        with self.assertRaises(build_media3.BuildError):
            build_media3.wsl_path('//server/share/media')

    def test_the_build_is_handed_to_the_script_inside_the_distribution(self):
        command = build_media3.wsl_command('Ubuntu-24.04', self.TREE, 'E:/dependencies/media3-repo', pathlib.PureWindowsPath('E:/repo'))
        self.assertEqual(command, ['wsl.exe', '-d', 'Ubuntu-24.04', '--', 'bash', '/mnt/e/repo/scripts/media3/wsl-build.sh',
                                   '--media3', '/home/user/ysc/media3/tree', '--repo', '/mnt/e/dependencies/media3-repo'])

    def test_the_scripts_run_inside_wsl_have_no_carriage_returns(self):
        for name in ('wsl-setup.sh', 'wsl-build.sh'):
            self.assertNotIn(b'\r', (ROOT / 'scripts/media3' / name).read_bytes(), name)


if __name__ == '__main__':
    unittest.main()
