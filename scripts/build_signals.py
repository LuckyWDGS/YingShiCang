"""Build libyscsignals.so (scripts/native/signals/signals.c) for both packages' processors into app/src/main/jniLibs.

The libraries are a few KB each and kept in Git, so the app's build needs no NDK. Run this again after a change to the
source; --check builds into a temporary folder and compares. The NDK is the one scripts/native/sources.lock.json names,
under the sdk.dir of local.properties (or ANDROID_HOME)."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'scripts/native/signals/signals.c'
LIBRARIES = ROOT / 'app/src/main/jniLibs'
NAME = 'libyscsignals.so'
# minSdk 24. x86_64 is for trying the library on an emulator's own runtime only (--abi); no package holds it.
TARGETS = {'arm64-v8a': 'aarch64-linux-android24', 'armeabi-v7a': 'armv7a-linux-androideabi24'}
TRIAL = {'x86_64': 'x86_64-linux-android24'}
# -fno-ident: the compiler's line about itself differs between the NDK's Windows and Linux builds, all else is the same.
FLAGS = ['-shared', '-fPIC', '-Os', '-Wall', '-Wextra', '-Werror', '-fvisibility=hidden', '-fno-ident', '-nostartfiles',
         '-Wl,-soname,' + NAME, '-Wl,-z,max-page-size=16384', '-Wl,--build-id=none', '-Wl,--gc-sections', '-s']


def sdk():
    properties = ROOT / 'local.properties'
    if properties.is_file():
        for line in properties.read_text(encoding='utf-8').splitlines():
            if line.startswith('sdk.dir='):
                return Path(line.split('=', 1)[1].strip().replace('\\:', ':').replace('\\\\', '/'))
    if os.environ.get('ANDROID_HOME'):
        return Path(os.environ['ANDROID_HOME'])
    raise SystemExit('No sdk.dir in local.properties and no ANDROID_HOME')


def compiler(version):
    host = 'windows-x86_64' if os.name == 'nt' else 'linux-x86_64'
    clang = sdk() / 'ndk' / version / 'toolchains/llvm/prebuilt' / host / 'bin' / ('clang.exe' if os.name == 'nt' else 'clang')
    if not clang.is_file():
        raise SystemExit(f'NDK {version} is not installed: {clang}')
    return clang


def build(folder, targets, version):
    clang = compiler(version)
    built = {}
    for abi, target in targets.items():
        # Absolute: the compiler runs in the source's folder.
        out = Path(folder).resolve() / abi / NAME
        out.parent.mkdir(parents=True, exist_ok=True)
        # A relative source name: the folder of whoever builds is nowhere in the library.
        subprocess.run([str(clang), '--target=' + target, *FLAGS, '-o', str(out), SOURCE.name], cwd=SOURCE.parent, check=True)
        built[abi] = out
    return built


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true', help='Compare the libraries kept in Git with a new build')
    parser.add_argument('--abi', choices=sorted({**TARGETS, **TRIAL}), help='One processor only, with --out')
    parser.add_argument('--out', type=Path, help='Another folder than app/src/main/jniLibs')
    args = parser.parse_args()
    if bool(args.abi) != bool(args.out):
        parser.error('--abi and --out go together')
    if args.check and args.abi:
        parser.error('--check compares the libraries kept in Git')
    version = json.loads((ROOT / 'scripts/native/sources.lock.json').read_text(encoding='utf-8'))['ndk']
    targets = {args.abi: {**TARGETS, **TRIAL}[args.abi]} if args.abi else TARGETS
    if not args.check:
        for abi, path in build(args.out or LIBRARIES, targets, version).items():
            print(f'{abi}: {path.stat().st_size} bytes')
        return 0
    with tempfile.TemporaryDirectory() as folder:
        stale = [abi for abi, path in build(folder, targets, version).items()
                 if not (LIBRARIES / abi / NAME).is_file() or (LIBRARIES / abi / NAME).read_bytes() != path.read_bytes()]
    print('Not what the source gives: ' + ', '.join(stale) if stale else 'The libraries are what the source gives')
    return int(bool(stale))


if __name__ == '__main__':
    sys.exit(main())
