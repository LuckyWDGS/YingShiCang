"""Run the repeatable local regression checks: Gradle (tests, the mobile compile, calls newer than the oldest Android),
the three service test roots, the R2 log Worker's tests (Node), the release script's tests, and the size of AGENTS.md."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
# Codex reads the first 32 KiB of AGENTS.md and drops the rest without saying so (project_doc_max_bytes). On
# 2026-12-05 the file was 38.9 KB and the cut fell inside the device-safety rules. History and evidence belong
# in docs/开发记录.md.
AGENTS_LIMIT = 32 * 1024


def agents_fits():
    size = (ROOT / 'AGENTS.md').stat().st_size
    if size > AGENTS_LIMIT:
        print(f'AGENTS.md is {size} bytes, over the {AGENTS_LIMIT} Codex reads: move history to docs/开发记录.md')
    return size <= AGENTS_LIMIT


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--offline', action='store_true', help='Use cached Gradle dependencies only')
    parser.add_argument('--with-apks', action='store_true', help='Also package TV and mobile debug APKs')
    args = parser.parse_args()
    gradle = str(ROOT / ('gradlew.bat' if os.name == 'nt' else 'gradlew'))
    # catvod's own tests (the shared HTTP client: proxies, redirects) were never part of the check until 2026-11-28,
    # quickjs's (what a JS source's timers and requests hold, released on its own thread) until 2026-12-12.
    tasks = [':app:testLeanbackDebugUnitTest', ':catvod:testDebugUnitTest', ':quickjs:testDebugUnitTest',
             ':app:compileMobileDebugJavaWithJavac']
    # Lint's fatal checks, as a release build runs them, NewApi among them (app/build.gradle): a method the oldest
    # supported Android lacks compiles, passes the JVM tests and works on the emulator. It ended every log upload
    # from Android 12 and older in 3.7.5 and 3.7.6 (2026-12-21).
    tasks += [':app:lintVitalLeanbackRelease']
    if args.with_apks:
        tasks += [':app:assembleLeanbackDebug', ':app:assembleMobileDebug']
    commands = [[gradle, *tasks, '--console=plain', *(['--offline'] if args.offline else [])],
                [sys.executable, '-m', 'unittest', 'discover', '-s', 'service', '-v'],
                [sys.executable, '-m', 'unittest', 'discover', '-s', 'service/aliyun_fc', '-v'],
                [sys.executable, '-m', 'unittest', 'discover', '-s', 'service/update_mirror', '-v'],
                [sys.executable, '-m', 'unittest', 'discover', '-s', 'scripts', '-v']]
    # The R2 log receiver is a Cloudflare Worker (JavaScript); Node's own test runner, no packages.
    node = shutil.which('node')
    failed = not agents_fits()
    if node:
        commands.append([node, '--test', 'service/r2_logs/worker.test.mjs'])
    else:
        print('Node.js not found: service/r2_logs/worker.test.mjs needs it (https://nodejs.org)')
        failed = True
    for command in commands:
        result = subprocess.run(command, cwd=ROOT)
        failed |= result.returncode != 0
    return int(failed)


if __name__ == '__main__':
    raise SystemExit(main())
