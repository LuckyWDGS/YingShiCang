"""Build the prepared Media3 tree into the Maven repository the app reads.

Media3 (with the FongMi overlay and the imported native libraries) is built by its own Gradle wrapper, apart from
this project's build, and comes in as packages: androidx.media3:media3-*:<version>-ysc in a directory repository.
The app's Android Gradle Plugin and Gradle are then no longer tied to the versions Media3's build logic needs.

    python scripts/build_media3.py            build, from media3.dir into media3.repo (local.properties)
    python scripts/build_media3.py --check    say whether the repository still matches the tree

Run it again after scripts/sync_media3_native.py, after a change to the Media3 tree or after preparing another
one: the native libraries are inside the packages, so the app gets new ones only through a new build here.
The repository is replaced as a whole; in the Media3 tree only its build output changes. Standard library only.

On Windows with the Media3 tree inside WSL (media3.dir=//wsl.localhost/<distribution>/..., user 2026-12-06: Media3
is packed in WSL, beside the native build), the build is handed to scripts/media3/wsl-build.sh in that
distribution, with the tools scripts/media3/wsl-setup.sh put there; --check reads the tree from Windows.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from xml.sax.saxutils import escape

ROOT = Path(__file__).resolve().parents[1]
RECIPE = ROOT / 'scripts/media3'
INIT_SCRIPT = RECIPE / 'packages.init.gradle'
SOURCE_LOCK = RECIPE / 'sources.lock.json'
NATIVE_LOCK = ROOT / 'scripts/native/sources.lock.json'
GROUP = 'androidx.media3'
MARKER = 'ysc-media3.json'
SUFFIX = '-ysc'
# What the app and the engine benchmark name; the modules these depend on are packed with them.
# lib-exoplayer-rtsp since 2026-12-20: without it Exo threw on rtsp:// live channels and the app ended.
MODULES = ['lib-common', 'lib-exoplayer', 'lib-exoplayer-dash', 'lib-exoplayer-hls', 'lib-exoplayer-rtsp',
           'lib-datasource-okhttp', 'lib-session', 'lib-ui', 'lib-ui-danmaku', 'lib-effect', 'lib-mpvplayer',
           'lib-decoder-ffmpeg']
NATIVE_FOLDERS = ['libraries/decoder_ffmpeg/src/main/jniLibs', 'libraries/mpvplayer/src/main/jniLibs']
NATIVE_MANIFEST = ('libraries/decoder_ffmpeg/src/main/resources/META-INF/androidx.media3.decoder.ffmpeg/'
                   'native-dependencies.properties')
NO_NATIVE = ('none', 'ci-stub')  # manifest.kind of a tree without the import: nothing to hold against the lock


class BuildError(Exception):
    pass


def sha256(path):
    digest = hashlib.sha256()
    with open(path, 'rb') as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def parse_properties(text):
    values = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith(('#', '!')) or '=' not in line:
            continue
        key, value = line.split('=', 1)
        values[key.strip()] = re.sub(r'\\(.)', r'\1', value.strip())
    return values


def local_properties(root=ROOT):
    path = root / 'local.properties'
    return parse_properties(path.read_text(encoding='utf-8-sig')) if path.is_file() else {}


def locations(media3=None, repo=None, environ=os.environ, local=None, root=ROOT):
    """The Media3 tree and the repository: as given, else the environment, local.properties, the default."""
    local = local_properties(root) if local is None else local
    media3 = media3 or environ.get('MEDIA3_DIR') or local.get('media3.dir') or '.dependencies/media'
    repo = repo or environ.get('MEDIA3_REPO') or local.get('media3.repo') or '.dependencies/media3-repo'
    return (root / media3).resolve(), (root / repo).resolve()


def wsl_place(path):
    """(distribution, path inside it) for a directory Windows reaches as //wsl.localhost/<distribution>/..., else None."""
    found = re.match(r'^//(?:wsl\.localhost|wsl\$)/([^/]+)(/.*)?$', str(path).replace(chr(92), '/'), re.IGNORECASE)
    return (found[1], found[2] or '/') if found else None


def wsl_path(path):
    """A Windows path as WSL sees it: its own files as they are, a drive under /mnt (WSL's default mount)."""
    inside = wsl_place(path)
    if inside:
        return inside[1]
    found = re.match(r'^([A-Za-z]):/*(.*)$', str(path).replace(chr(92), '/'))
    if not found:
        raise BuildError(f'{path} 不是 WSL 里能访问的位置（要么在 WSL 里，要么在某个盘符下）')
    return f"/mnt/{found[1].lower()}/{found[2]}".rstrip('/')


def wsl_command(distribution, media3, repo, root=ROOT):
    return ['wsl.exe', '-d', distribution, '--', 'bash', wsl_path(root / 'scripts/media3/wsl-build.sh'),
            '--media3', wsl_path(media3), '--repo', wsl_path(repo)]


def build_in_wsl(distribution, media3, repo):
    print(f'Media3 目录在 WSL（{distribution}）里，交给那里构建', flush=True)
    if subprocess.run(wsl_command(distribution, media3, repo)).returncode:
        raise BuildError('WSL 里的 Media3 构建失败，见上面的输出')


def artifact_id(module):
    """lib-exoplayer-hls is published as media3-exoplayer-hls (Media3Modules.kt); true of every module packed here."""
    if not module.startswith('lib-'):
        raise BuildError(f'不认识的 Media3 模块名：{module}')
    return 'media3-' + module[len('lib-'):]


def release_version(media3):
    catalog = media3 / 'gradle/libs.versions.toml'
    found = catalog.is_file() and re.search(r'^releaseVersion\s*=\s*"([^"]+)"', catalog.read_text(encoding='utf-8'),
                                            re.MULTILINE)
    if not found:
        raise BuildError(f'{media3} 不是准备好的 Media3 目录（gradle/libs.versions.toml 里读不到 releaseVersion）')
    return found[1] + SUFFIX


def wanted_version(root=ROOT):
    """The version the app asks for (gradle/libs.versions.toml)."""
    catalog = (root / 'gradle/libs.versions.toml').read_text(encoding='utf-8')
    found = re.search(r'^media3\s*=\s*"([^"]+)"', catalog, re.MULTILINE)
    if not found:
        raise BuildError('gradle/libs.versions.toml 里没有 media3 版本')
    return found[1]


def native_manifest(media3):
    manifest = media3 / NATIVE_MANIFEST
    return parse_properties(manifest.read_text(encoding='utf-8')) if manifest.is_file() else {}


def native_state(media3):
    """Which native libraries the tree holds. A tree without the import (GitHub's check) says so."""
    kind = native_manifest(media3).get('manifest.kind', '')
    files = {}
    for folder in NATIVE_FOLDERS:
        base = media3 / folder
        if base.is_dir():
            for path in sorted(base.rglob('*.so')):
                files[path.relative_to(media3).as_posix()] = sha256(path)
    return {'kind': kind or 'none', 'files': files}


def lock_problems(media3, source_lock=None, native_lock=None):
    """Where the tree is not what the two lock files name: the Media3 source, and what its native libraries were
    built from (sync_media3_native.py writes that into the tree).

    The packages are only ever compared with the tree. A lock changed without the tree following it would be
    released as the tree still is, without a word (2026-12-21: the lock named another FFmpeg than the tree held).
    """
    source_lock = json.loads(SOURCE_LOCK.read_text(encoding='utf-8')) if source_lock is None else source_lock
    native_lock = json.loads(NATIVE_LOCK.read_text(encoding='utf-8')) if native_lock is None else native_lock
    problems = []
    different = [name for name, expected in sorted(source_lock['files'].items())
                 if not (media3 / name).is_file()
                 or hashlib.sha256((media3 / name).read_text(encoding='utf-8').encode()).hexdigest() != expected]
    if different:
        problems.append(f"Media3 目录里有 {len(different)} 个源码文件和 scripts/media3/sources.lock.json 不一致（如 {different[0]}）："
                        '用 scripts/prepare_media.py 另备一份目录，导入原生库后重新打包')
    manifest = native_manifest(media3)
    if manifest.get('manifest.kind', 'none') not in NO_NATIVE:
        reasons, unrecorded = [], []
        for name, source in native_lock['sources'].items():
            commit, patch = manifest.get(f'{name}.commit'), manifest.get(f'{name}.patch.sha256')
            if commit and commit != source['commit']:
                reasons.append(f"{name} 锁定的是 {source['commit'][:8]}，目录里是 {commit[:8]}")
            elif not commit or not patch:
                unrecorded.append(name)
            elif patch != source.get('patchSha256', 'none'):
                reasons.append(f'{name} 的补丁和锁定的不同')
        if unrecorded:
            reasons.append(f"{'、'.join(unrecorded)} 用的是哪个版本和补丁，导入时没有记下")
        if reasons:
            problems.append(f"Media3 目录里的原生库和 scripts/native/sources.lock.json 不一致（{'；'.join(reasons)}）："
                            '先用 scripts/sync_media3_native.py 导入按锁定编出的原生库，再重新打包')
    return problems


def source_state(media3, lock=None):
    """One hash over the files of the FongMi overlay (sources.lock.json names them) as the tree has them now."""
    lock = json.loads(SOURCE_LOCK.read_text(encoding='utf-8')) if lock is None else lock
    digest = hashlib.sha256()
    for relative in sorted(lock['files']):
        path = media3 / relative
        digest.update(f"{relative}\0{sha256(path) if path.is_file() else ''}\n".encode())
    return digest.hexdigest()


def fingerprint(media3):
    """What a repository was built from: the source, the packing recipe and the native libraries."""
    return {'version': release_version(media3), 'sourceSha256': source_state(media3),
            'recipeSha256': sha256(INIT_SCRIPT), 'modules': MODULES, 'native': native_state(media3)}


def read_marker(repo):
    path = repo / MARKER
    return json.loads(path.read_text(encoding='utf-8')) if path.is_file() else None


def stale_reasons(built, now, wanted):
    """Why a repository does not serve the tree as it is now; empty when it does."""
    if built is None:
        return ['还没有构建过 Media3 包']
    reasons = []
    if built.get('version') != wanted:
        reasons.append(f"仓库里是 {built.get('version')}，应用要的是 {wanted}")
    if built.get('sourceSha256') != now['sourceSha256']:
        reasons.append('Media3 源码变了')
    if built.get('recipeSha256') != now['recipeSha256'] or built.get('modules') != now['modules']:
        reasons.append('打包方式变了（scripts/media3/packages.init.gradle 或模块列表）')
    if built.get('native') != now['native']:
        reasons.append('原生库变了（sync_media3_native.py 导入之后没有重新打包）')
    return reasons


def release_problems(media3, repo, source_lock=None, native_lock=None):
    """What stands between this repository and a formal release (scripts/release.py)."""
    try:
        now = fingerprint(media3)
        reasons = stale_reasons(read_marker(repo), now, wanted_version())
    except BuildError as error:
        return [str(error)]
    problems = lock_problems(media3, source_lock, native_lock)
    if reasons:
        problems.append(f"Media3 包要重新生成（python scripts/build_media3.py）：{'；'.join(reasons)}")
    elif not now['native']['files'] or now['native']['kind'] in NO_NATIVE:
        problems.append('Media3 目录里没有导入原生库（scripts/sync_media3_native.py），打出的包不能用 MPV 和 FFmpeg 软解')
    return problems


def parse_description(text):
    """Lines written by packages.init.gradle: "api|runtime project :lib-x" or "api|runtime module g:a:v [-g:a ...]"."""
    dependencies = []
    for line in text.splitlines():
        parts = line.split()
        if not parts:
            continue
        if len(parts) < 3 or parts[0] not in ('api', 'runtime') or parts[1] not in ('project', 'module'):
            raise BuildError(f'读不懂的依赖描述：{line}')
        scope = 'compile' if parts[0] == 'api' else 'runtime'
        excluded = [tuple(part[1:].split(':')) for part in parts[3:]]
        if any(not part.startswith('-') for part in parts[3:]) or any(len(rule) != 2 for rule in excluded):
            raise BuildError(f'读不懂的依赖描述：{line}')
        if parts[1] == 'project':
            dependencies.append((GROUP, artifact_id(parts[2].lstrip(':')), None, scope, excluded))
        else:
            coordinates = parts[2].split(':')
            if len(coordinates) != 3 or not all(coordinates):
                raise BuildError(f'读不懂的依赖坐标：{line}')
            dependencies.append((*coordinates, scope, excluded))
    return dependencies


def pom(artifact, version, dependencies):
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             '<project xmlns="http://maven.apache.org/POM/4.0.0">',
             '  <modelVersion>4.0.0</modelVersion>',
             f'  <groupId>{GROUP}</groupId>',
             f'  <artifactId>{escape(artifact)}</artifactId>',
             f'  <version>{escape(version)}</version>',
             '  <packaging>aar</packaging>',
             '  <dependencies>']
    for group, name, dependency_version, scope, excluded in dependencies:
        lines += ['    <dependency>',
                  f'      <groupId>{escape(group)}</groupId>',
                  f'      <artifactId>{escape(name)}</artifactId>',
                  f'      <version>{escape(dependency_version or version)}</version>',
                  f'      <scope>{scope}</scope>']
        if excluded:
            lines.append('      <exclusions>')
            for excluded_group, excluded_name in excluded:
                lines += ['        <exclusion>',
                          f'          <groupId>{escape(excluded_group)}</groupId>',
                          f'          <artifactId>{escape(excluded_name)}</artifactId>',
                          '        </exclusion>']
            lines.append('      </exclusions>')
        lines.append('    </dependency>')
    lines += ['  </dependencies>', '</project>', '']
    return '\n'.join(lines)


def assemble(packed, repo, mark):
    """Lay the packed modules out as a Maven repository in a new directory `repo`."""
    version = mark['version']
    modules = (packed / 'modules.txt').read_text(encoding='utf-8').split()
    missing = [module for module in MODULES if module not in modules]
    if missing:
        raise BuildError(f"Media3 构建没有打出 {'、'.join(missing)}")
    names = {artifact_id(module) for module in modules}
    for module in modules:
        artifact = artifact_id(module)
        dependencies = parse_description((packed / f'{module}.txt').read_text(encoding='utf-8'))
        unknown = [name for group, name, *_ in dependencies if group == GROUP and name not in names]
        if unknown:
            raise BuildError(f"{module} 依赖的 {'、'.join(unknown)} 没有一起打包")
        folder = repo / GROUP.replace('.', '/') / artifact / version
        folder.mkdir(parents=True)
        shutil.copyfile(packed / f'{module}.aar', folder / f'{artifact}-{version}.aar')
        (folder / f'{artifact}-{version}.pom').write_text(pom(artifact, version, dependencies), encoding='utf-8')
    (repo / MARKER).write_text(json.dumps(dict(mark, packages=sorted(names)), indent=2) + '\n', encoding='utf-8')
    return sorted(names)


def gradle_command(media3, packed):
    wrapper = media3 / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
    if not wrapper.is_file():
        raise BuildError(f'{media3} 里没有 Gradle wrapper')
    # sh: the wrapper script may have lost its executable bit on the way. No daemon: Media3 asks for a 7 GB one
    # (its gradle.properties), which would stay behind after a build that is run rarely.
    command = [str(wrapper)] if os.name == 'nt' else ['sh', str(wrapper)]
    return [*command, '--init-script', str(INIT_SCRIPT), f'-Dysc.out={packed}', f"-Dysc.modules={','.join(MODULES)}",
            'yscMedia3Packages', '--console=plain', '--no-daemon']


def build(media3, repo, environ=os.environ):
    mark = fingerprint(media3)
    wanted = wanted_version()
    if mark['version'] != wanted:
        raise BuildError(f"Media3 目录是 {mark['version']}，gradle/libs.versions.toml 要的是 {wanted}")
    # Built on its own, Media3 has no local.properties to find the Android SDK in; this project's has it.
    environment = dict(environ)
    sdk = local_properties().get('sdk.dir')
    if sdk and not environment.get('ANDROID_HOME'):
        environment['ANDROID_HOME'] = sdk
    repo.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='media3-packed-', dir=repo.parent) as work:
        packed = Path(work) / 'packed'
        print(f'用 Media3 自己的 Gradle 构建：{media3}', flush=True)
        if subprocess.run(gradle_command(media3, packed), cwd=media3, env=environment).returncode:
            raise BuildError('Media3 构建失败，见上面的输出')
        fresh = Path(work) / 'repo'
        packages = assemble(packed, fresh, mark)
        if repo.exists():
            if not (repo / MARKER).is_file() and any(repo.iterdir()):
                raise BuildError(f'{repo} 不是本脚本生成的目录，不会覆盖它')
            shutil.rmtree(repo)
        fresh.rename(repo)
    native = mark['native']
    print(f"已生成 {repo}：{len(packages)} 个包，版本 {mark['version']}，原生库 {len(native['files'])} 个（{native['kind']}）")
    if not native['files']:
        print('注意：这个 Media3 目录没有导入原生库，打出的应用不能用 MPV 和 FFmpeg 软解，只适合跑检查。')
    note_lock_problems(media3)


def note_lock_problems(media3):
    """Only said here: building again does not cure it. A formal release stops at it (release_problems)."""
    for problem in lock_problems(media3):
        print(f'注意：{problem}')


def check(media3, repo):
    reasons = stale_reasons(read_marker(repo), fingerprint(media3), wanted_version())
    if reasons:
        raise BuildError(f"{repo} 需要重新生成（python scripts/build_media3.py）：{'；'.join(reasons)}")
    print(f'{repo} 与 {media3} 一致')
    note_lock_problems(media3)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--media3', help='Prepared Media3 tree (default: MEDIA3_DIR, media3.dir, .dependencies/media)')
    parser.add_argument('--repo', help='Repository to write (default: MEDIA3_REPO, media3.repo, .dependencies/media3-repo)')
    parser.add_argument('--check', action='store_true', help='Only say whether the repository matches the tree')
    arguments = parser.parse_args(argv)
    try:
        media3, repo = locations(arguments.media3, arguments.repo)
        inside = wsl_place(media3) if os.name == 'nt' else None
        if arguments.check:
            check(media3, repo)
        elif inside:
            build_in_wsl(inside[0], media3, repo)
        else:
            build(media3, repo)
    except BuildError as error:
        print(error, file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
