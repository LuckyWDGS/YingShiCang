"""Check, build and publish a formal TV release, in three steps that each stop at the first thing missing.

    python scripts/release.py check              what a release needs, without building
    python scripts/release.py build              check, signed build, Release/<version>/ with the manifest
    python scripts/release.py publish            GitHub release from Release/<version>/, then the update mirror

The version is the one in app/build.gradle. Signing, the log receivers' addresses (R2 first, Aliyun as the
fallback) and the update mirror's address come from the untracked local.properties and r2-mirror.properties of this checkout or of the main
one (a worktree has neither), and reach Gradle through its environment and -P properties; none of their
values is printed. Before 2026-12-05 these steps were typed by hand from docs/build.md, and a build made
without r2-mirror.properties came out asking GitHub only, with nothing saying so: `build` now looks for
every address inside the packages it made. Nothing here touches a device: try the packages on LDPlayer
between `build` and `publish`. Standard library only.
"""
import argparse
import hashlib
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import zipfile

import build_media3

ROOT = pathlib.Path(__file__).resolve().parents[1]
ABIS = {"arm64-v8a": "leanback-arm64_v8a.apk", "armeabi-v7a": "leanback-armeabi_v7a.apk"}
APK_OUTPUT = "app/build/outputs/apk/leanback/release"
MAPPING = "app/build/outputs/mapping/leanbackRelease/mapping.txt"
MIN_VERSION = re.compile(r"<!--\s*ysc-min-version:\s*([0-9]+(?:\.[0-9]+){1,3})\s*-->")
NOTE_GROUPS = ("新功能", "体验优化", "问题修复", "安装说明")
NOTE_CODE = re.compile(r"`[^`]*`")
NOTE_FOREIGN = re.compile(r"</?[A-Za-z][A-Za-z0-9]*(?:\s+[A-Za-z-]+(?:\s*=\s*(?:\"[^\"]*\"|'[^']*'|[^\s>]+))?)*\s*/?>|!\[|^\s*\|")
NOTE_BULLET = re.compile(r"- \*\*[^*\s][^*]*\*\* \S")
IMPORTANT = re.compile(r"<!--\s*ysc-important:\s*\S.*?-->", re.DOTALL)


class ReleaseError(Exception):
    """Something a release needs is missing or wrong; the message says what, never a secret's value."""


# ---- configuration

def checkouts(root=ROOT):
    """This checkout, then the main one: the untracked settings and Release/ exist only there."""
    roots = [root]
    try:
        common = subprocess.run(["git", "-C", str(root), "rev-parse", "--path-format=absolute", "--git-common-dir"],
                                capture_output=True, text=True, check=True).stdout.strip()
        roots.append(pathlib.Path(common).parent)
    except (OSError, subprocess.CalledProcessError):
        pass
    return list(dict.fromkeys(roots))


def parse_properties(text):
    """A Java properties file as far as these files use one: key=value, # comments, backslash escapes."""
    values = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line[0] in "#!" or "=" not in line:
            continue
        key, value = line.split("=", 1)
        values[key.strip()] = re.sub(r"\\(.)", r"\1", value.strip())
    return values


def read_properties(name, roots):
    for root in roots:
        path = root / name
        if path.is_file():
            return parse_properties(path.read_text(encoding="utf-8-sig"))
    return {}


def read_version(gradle):
    """versionName and versionCode as app/build.gradle gives them when no -P property is passed."""
    name = re.search(r"gradleProperty\('appVersionName'\)\.getOrElse\('([^']+)'\)", gradle)
    code = re.search(r"gradleProperty\('appVersionCode'\)\.getOrElse\('([0-9]+)'\)", gradle)
    if not name or not code:
        raise ReleaseError("app/build.gradle 里读不到版本号和 versionCode")
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", name[1]):
        raise ReleaseError(f"版本号应为 x.y.z：{name[1]}")
    return name[1], int(code[1])


def settings(environ, local, mirror):
    """What the build is handed. The environment wins, as it does in app/build.gradle."""
    def pick(variable, key):
        return (environ.get(variable) or local.get(key) or "").strip()
    store_password = pick("YSC_STORE_PASSWORD", "ysc.storePassword")
    return {"store": pick("YSC_KEYSTORE", "ysc.storeFile"), "alias": pick("YSC_KEY_ALIAS", "ysc.keyAlias"),
            "store_password": store_password, "key_password": pick("YSC_KEY_PASSWORD", "ysc.keyPassword") or store_password,
            "log_url": local.get("ysc.logUploadUrl", "").strip(), "log_r2_url": local.get("ysc.logUploadR2Url", "").strip(),
            "mirror_url": mirror.get("r2.publicUrl", "").strip().rstrip("/"),
            "sdk": pick("ANDROID_HOME", "sdk.dir"), "media3": pick("MEDIA3_DIR", "media3.dir"),
            "media3_repo": pick("MEDIA3_REPO", "media3.repo"), "python": pick("PYTHON_BUILD", "python.build")}


def setting_problems(values, is_file=os.path.isfile):
    problems = []
    if not values["store"]:
        problems.append("没有签名文件：local.properties 的 ysc.storeFile 或环境变量 YSC_KEYSTORE")
    elif not is_file(values["store"]):
        problems.append("签名文件不存在（ysc.storeFile / YSC_KEYSTORE 指向的路径）")
    if not values["alias"] or not values["store_password"]:
        problems.append("签名配置不全：ysc.keyAlias、ysc.storePassword")
    if not re.fullmatch(r"https://[^\s/]+\S*", values["log_url"]):
        problems.append("没有日志接收地址：local.properties 的 ysc.logUploadUrl（HTTPS）")
    if not re.fullmatch(r"https://[^\s/]+\S*", values["log_r2_url"]) or "example." in values["log_r2_url"]:
        problems.append("没有 R2 日志接收地址：local.properties 的 ysc.logUploadR2Url（HTTPS，docs/日志上传-R2部署.md）")
    if not re.fullmatch(r"https://[^\s/]+\S*", values["mirror_url"]) or "example.com" in values["mirror_url"]:
        problems.append("没有更新镜像地址：r2-mirror.properties 的 r2.publicUrl（HTTPS）；缺了它打出的包只连 GitHub")
    return problems


def version_tuple(version):
    return tuple(int(part) for part in version.split("."))


def notes_problems(text, version):
    """The release body keeps the forced-update marker and its reason (AGENTS.md, Releases)."""
    problems = []
    minimum = MIN_VERSION.search(text)
    if not minimum:
        problems.append("更新说明里没有 <!-- ysc-min-version: … --> 标记（默认原样保留上一版的）")
    elif version_tuple(minimum[1]) > version_tuple(version):
        problems.append(f"ysc-min-version {minimum[1]} 高于本次版本 {version}，不会生效")
    if not IMPORTANT.search(text):
        problems.append("更新说明里没有 <!-- ysc-important: … --> 原因行")
    body = MIN_VERSION.sub("", IMPORTANT.sub("", text)).strip()
    if not body:
        return [*problems, "更新说明没有正文"]
    return problems + style_problems(body)


def style_problems(body):
    """The form of the release page (user 2026-12-27; docs/发布说明.md): groups, and in each bullet first what it is about,
    in bold. TVs show the same text in their update window, and those already out draw tables, HTML and pictures as they
    are written."""
    problems, group, bullets = [], None, 0
    for number, line in enumerate(re.sub(r"<!--.*?-->", "", body, flags=re.DOTALL).splitlines(), 1):
        if not line.strip():
            continue
        where = f"更新说明正文：{line.strip()[:24]}"
        if line.startswith("### "):
            name = line[4:].strip()
            if group is not None and not bullets:
                problems.append(f"更新说明的分组「{NOTE_GROUPS[group]}」下面没有内容")
            bullets = 0
            if name not in NOTE_GROUPS:
                problems.append(f"{where} —— 分组只用 {'、'.join(NOTE_GROUPS)}")
            elif group is not None and NOTE_GROUPS.index(name) <= group:
                problems.append(f"{where} —— 分组按 {'、'.join(NOTE_GROUPS)} 的顺序，各一次")
            else:
                group = NOTE_GROUPS.index(name)
        elif NOTE_FOREIGN.search(NOTE_CODE.sub("", line)):
            problems.append(f"{where} —— 不能有表格、HTML 或图片，旧版本的更新窗口会原样显示")
        elif not NOTE_BULLET.match(line):
            problems.append(f"{where} —— 每条写成「- **说的是什么** 一句话」，正文里不再写版本标题")
        elif group is None and not problems:
            problems.append(f"{where} —— 前面要有分组标题")
        else:
            bullets += 1
    if not problems and not bullets:
        problems.append("更新说明的最后一个分组下面没有内容" if group is not None else "更新说明没有正文")
    return problems


def document_problems(readme, agents, version, code):
    problems = []
    if not re.search(rf"^\*\*{re.escape(version)}\*\*\s*$", readme, re.MULTILINE):
        problems.append(f"README「最近更新」里没有 {version} 这一版")
    if f"Current version is {version} / versionCode {code}" not in agents:
        problems.append(f"AGENTS.md 的 Current version 不是 {version} / versionCode {code}")
    return problems


# ---- the packages

def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def missing_addresses(apk, addresses):
    """Names of the addresses that are in none of the package's dex files. BuildConfig's constants are
    compiled into the code that uses them, so an address the build did not get is simply not there."""
    with zipfile.ZipFile(apk) as archive:
        code = [archive.read(name) for name in archive.namelist() if re.fullmatch(r"classes[0-9]*\.dex", name)]
    return [name for name, address in addresses.items()
            if not address or not any(address.encode("ascii", "ignore") in dex for dex in code)]


def has_signal_library(apk, abi):
    """The library the crash lines ask for a signal's handler (scripts/build_signals.py): without it they say kernel=? only."""
    with zipfile.ZipFile(apk) as archive:
        return f"lib/{abi}/libyscsignals.so" in archive.namelist()


def release_names(version):
    return {abi: f"YingShiCang-{version}-tv-{abi}.apk" for abi in ABIS}


def manifest_problems(directory, version):
    """The files in Release/<version>/ are still the ones the manifest was written for."""
    path = directory / "release-manifest.json"
    if not path.is_file():
        return [f"没有 {path}：先运行 build"]
    manifest = json.loads(path.read_text(encoding="utf-8"))
    problems = []
    if manifest.get("versionName") != version:
        problems.append(f"清单是 {manifest.get('versionName')} 的，不是 {version}")
    for package in manifest.get("packages", []):
        apk = directory / package["file"]
        if not apk.is_file():
            problems.append(f"缺少安装包 {package['file']}")
        elif apk.stat().st_size != package["bytes"] or sha256(apk) != package["sha256"]:
            problems.append(f"{package['file']} 在生成清单后变了")
    if len(manifest.get("packages", [])) != len(ABIS):
        problems.append("清单里不是两个安装包")
    return problems


# ---- steps

def say(message):
    print(message, flush=True)


def stop_on(problems):
    if problems:
        raise ReleaseError("不能继续：\n" + "\n".join(f"  - {problem}" for problem in problems))


def git(*arguments):
    return subprocess.run(["git", "-C", str(ROOT), *arguments], capture_output=True, text=True, encoding="utf-8", errors="replace")


def published(version, run=subprocess.run):
    """True, False, or None when GitHub could not be asked (gh missing, signed out, no network)."""
    try:
        result = run(["gh", "release", "view", f"v{version}", "--repo", "LuckyWDGS/YingShiCang", "--json", "tagName"],
                     capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=60)
    except (OSError, subprocess.TimeoutExpired):
        return None
    if result.returncode == 0:
        return True
    return False if "release not found" in (result.stderr or "").lower() else None


def prepare(arguments):
    """Everything `check` looks at; returns what the later steps need."""
    roots = checkouts()
    version, code = read_version((ROOT / "app" / "build.gradle").read_text(encoding="utf-8"))
    values = settings(os.environ, read_properties("local.properties", roots), read_properties("r2-mirror.properties", roots))
    problems = setting_problems(values)
    # The native libraries reach the app inside the Media3 packages: packages older than the tree they were
    # built from, or built from a tree without the libraries, must not become a release.
    media3, repo = build_media3.locations(values["media3"], values["media3_repo"])
    values["media3_repo"] = str(repo)
    problems += build_media3.release_problems(media3, repo)
    problems += document_problems((ROOT / "README.md").read_text(encoding="utf-8"),
                                  (ROOT / "AGENTS.md").read_text(encoding="utf-8"), version, code)
    if not arguments.allow_dirty and git("status", "--porcelain", "--untracked-files=no").stdout.strip():
        problems.append("有未提交的改动：正式包从提交过的代码构建（--allow-dirty 可跳过）")
    state = published(version)
    if state:
        problems.append(f"v{version} 已经发布过：发布过的版本号不能再用")
    elif state is None:
        say("提示：没能向 GitHub 确认这个版本号是否已发布（gh 不可用或没有网络）。")
    stop_on(problems)
    return version, code, values, roots[-1] / "Release" / version


def check(arguments):
    version, code, _, directory = prepare(arguments)
    say(f"可以构建 {version} / versionCode {code}：签名、日志接收地址、更新镜像地址、Media3 包、README 和 AGENTS.md 都齐了。")
    say(f"产物将放在 {directory}")


def build(arguments):
    version, code, values, directory = prepare(arguments)
    names = release_names(version)
    taken = [name for name in [*names.values(), "release-manifest.json"] if (directory / name).exists()]
    if taken and not arguments.overwrite:
        raise ReleaseError(f"{directory} 里已经有 {'、'.join(taken)}（确认是没发布过的旧产物后加 --overwrite）")
    environment = dict(os.environ, YSC_KEYSTORE=values["store"], YSC_KEY_ALIAS=values["alias"],
                       YSC_STORE_PASSWORD=values["store_password"], YSC_KEY_PASSWORD=values["key_password"])
    for variable, key in (("ANDROID_HOME", "sdk"), ("MEDIA3_REPO", "media3_repo"), ("PYTHON_BUILD", "python")):
        if values[key]:
            environment.setdefault(variable, values[key])
    gradle = str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    say(f"构建 {version} / versionCode {code} …")
    result = subprocess.run([gradle, ":app:assembleLeanbackRelease", f"-PappVersionCode={code}", f"-PappVersionName={version}",
                             f"-PlogUploadUrl={values['log_url']}", f"-PlogUploadR2Url={values['log_r2_url']}",
                             f"-PupdateMirrorUrl={values['mirror_url']}",
                             "--console=plain"], cwd=ROOT, env=environment)
    if result.returncode:
        raise ReleaseError("Gradle 构建失败，见上面的输出")
    built = {abi: ROOT / APK_OUTPUT / name for abi, name in ABIS.items()}
    problems = []
    for abi, apk in built.items():
        if not apk.is_file():
            problems.append(f"构建没有生成 {apk.name}")
            continue
        missing = missing_addresses(apk, {"更新镜像地址": values["mirror_url"], "日志接收地址": values["log_url"],
                                          "R2 日志接收地址": values["log_r2_url"]})
        if missing:
            problems.append(f"{apk.name} 里没有{'、'.join(missing)}")
        if not has_signal_library(apk, abi):
            problems.append(f"{apk.name} 里没有 libyscsignals.so（崩溃日志靠它说明信号由谁处理）")
    mapping = ROOT / MAPPING
    if not mapping.is_file():
        problems.append("没有 mapping.txt（还原崩溃堆栈要用）")
    stop_on(problems)
    (directory / "mapping").mkdir(parents=True, exist_ok=True)
    for abi, apk in built.items():
        shutil.copy2(apk, directory / names[abi])
    shutil.copy2(mapping, directory / "mapping" / "mapping.txt")
    command = [sys.executable, str(ROOT / "scripts" / "github_release_manifest.py"), "--arm64", str(directory / names["arm64-v8a"]),
               "--armv7", str(directory / names["armeabi-v7a"]), "--output", str(directory / "release-manifest.json")]
    if values["sdk"]:
        command += ["--sdk", values["sdk"]]
    if arguments.overwrite:
        command.append("--overwrite")
    if subprocess.run(command, cwd=ROOT, env=environment).returncode:
        raise ReleaseError("安装包没有通过清单生成器的核对，见上面的输出")
    manifest = json.loads((directory / "release-manifest.json").read_text(encoding="utf-8"))
    if (manifest["versionName"], manifest["versionCode"]) != (version, code):
        raise ReleaseError(f"安装包是 {manifest['versionName']} / {manifest['versionCode']}，不是 {version} / {code}")
    for package in manifest["packages"]:
        say(f"{package['file']}  {package['bytes']} 字节  sha256 {package['sha256']}")
    say(f"产物在 {directory}（安装包、release-manifest.json、mapping/mapping.txt），两个包里都有更新镜像和日志接收地址。")
    say(f"下一步：在雷电上装上验证，写好 {directory / 'RELEASE_NOTES.md'}，推送标签 v{version}，再运行 publish。")


def publish(arguments):
    version, _ = read_version((ROOT / "app" / "build.gradle").read_text(encoding="utf-8"))
    directory = checkouts()[-1] / "Release" / version
    notes = pathlib.Path(arguments.notes) if arguments.notes else directory / "RELEASE_NOTES.md"
    problems = manifest_problems(directory, version)
    if not notes.is_file():
        problems.append(f"没有更新说明 {notes}")
    else:
        problems += notes_problems(notes.read_text(encoding="utf-8-sig"), version)
    if not git("ls-remote", "--tags", "origin", f"refs/tags/v{version}").stdout.strip():
        problems.append(f"远端没有标签 v{version}：先打标签并推送")
    state = published(version)
    if state:
        problems.append(f"v{version} 已经发布过")
    elif state is None:
        problems.append("连不上 GitHub 或 gh 没有登录")
    stop_on(problems)
    minimum = MIN_VERSION.search(notes.read_text(encoding="utf-8-sig"))[1]
    say(f"将发布 v{version}（强制更新线 ysc-min-version {minimum}）：{directory}")
    if not arguments.yes and input(f"发布后不能撤回同名版本。输入版本号 {version} 确认：").strip() != version:
        raise ReleaseError("没有确认，未发布")
    files = [str(directory / name) for name in [*release_names(version).values(), "release-manifest.json"]]
    if subprocess.run(["gh", "release", "create", f"v{version}", "--repo", "LuckyWDGS/YingShiCang", "--verify-tag",
                       "--title", f"影视仓 {version}", "--notes-file", str(notes), "--latest", *files], cwd=ROOT).returncode:
        raise ReleaseError("gh release create 失败，见上面的输出；到 GitHub 上看这个版本停在哪一步")
    say(f"v{version} 已发布，开始同步更新镜像 …")
    if subprocess.run([sys.executable, str(ROOT / "service" / "update_mirror" / "r2_sync.py")], cwd=ROOT).returncode:
        raise ReleaseError("GitHub 上已发布，但镜像没有同步成功：再运行 python service/update_mirror/r2_sync.py，直到它报告公开地址核对通过")
    say("发布完成：GitHub Release 和更新镜像都是这个版本。")


def main(argv=None):
    parser = argparse.ArgumentParser(description="检查、构建并发布电视版正式包（版本取自 app/build.gradle）")
    commands = parser.add_subparsers(dest="command", required=True)
    for name, text in (("check", "只检查发版需要的东西，不构建"), ("build", "检查、构建正式包并生成 Release/<版本>/")):
        command = commands.add_parser(name, help=text)
        command.add_argument("--allow-dirty", action="store_true", help="有未提交的改动也继续（只用于试构建）")
        if name == "build":
            command.add_argument("--overwrite", action="store_true", help="替换 Release/<版本>/ 里尚未发布的旧产物")
    command = commands.add_parser("publish", help="把 Release/<版本>/ 发布到 GitHub，再同步更新镜像")
    command.add_argument("--notes", help="更新说明文件，默认 Release/<版本>/RELEASE_NOTES.md")
    command.add_argument("--yes", action="store_true", help="不再询问确认")
    arguments = parser.parse_args(argv)
    try:
        {"check": check, "build": build, "publish": publish}[arguments.command](arguments)
    except ReleaseError as error:
        say(str(error))
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
