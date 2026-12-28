import json
import pathlib
import tempfile
import unittest
import zipfile

import release

GRADLE = """
        versionCode providers.gradleProperty('appVersionCode').getOrElse('124').toInteger()
        versionName providers.gradleProperty('appVersionName').getOrElse('3.6.11')
"""
NOTES = "### 问题修复\n- **搜索** 一处问题\n\n<!-- ysc-min-version: 2.1.0 -->\n<!-- ysc-important: 旧版本无法更新 -->\n"
COMPLETE = {"ysc.storeFile": "E:/keys/release.jks", "ysc.keyAlias": "ysc", "ysc.storePassword": "secret-one",
            "ysc.logUploadUrl": "https://logs.example.net", "ysc.logUploadR2Url": "https://logs.mirror.test/upload",
            "sdk.dir": "C:/Android/Sdk"}
MIRROR = {"r2.publicUrl": "https://dl.mirror.test/"}


class SettingsTests(unittest.TestCase):
    def test_version_comes_from_the_build_file(self):
        self.assertEqual(release.read_version(GRADLE), ("3.6.11", 124))
        with self.assertRaises(release.ReleaseError):
            release.read_version(GRADLE.replace("3.6.11", "3.6.11-beta"))
        with self.assertRaises(release.ReleaseError):
            release.read_version("versionName '3.6.11'")

    def test_properties_as_android_studio_writes_them(self):
        values = release.parse_properties("# comment\nsdk.dir=C\\:\\\\Android\\\\Sdk\n\nysc.keyAlias = ysc \nbroken line\n")
        self.assertEqual(values, {"sdk.dir": "C:\\Android\\Sdk", "ysc.keyAlias": "ysc"})

    def test_complete_settings_have_no_problems(self):
        values = release.settings({}, COMPLETE, MIRROR)
        self.assertEqual(release.setting_problems(values, is_file=lambda path: True), [])
        self.assertEqual(values["key_password"], "secret-one")
        self.assertEqual(values["mirror_url"], "https://dl.mirror.test")

    def test_the_environment_wins_over_the_file(self):
        values = release.settings({"YSC_KEYSTORE": "D:/other.jks", "ANDROID_HOME": "D:/Sdk"}, COMPLETE, MIRROR)
        self.assertEqual((values["store"], values["sdk"]), ("D:/other.jks", "D:/Sdk"))

    def test_each_missing_setting_is_named_and_no_value_is_shown(self):
        values = release.settings({}, {"ysc.storeFile": "E:/keys/release.jks", "ysc.storePassword": "secret-one"}, {})
        problems = release.setting_problems(values, is_file=lambda path: False)
        self.assertEqual(len(problems), 5)
        text = "\n".join(problems)
        for word in ("签名文件不存在", "ysc.keyAlias", "ysc.logUploadUrl", "ysc.logUploadR2Url", "r2.publicUrl"):
            self.assertIn(word, text)
        self.assertNotIn("secret-one", text)
        self.assertNotIn("E:/keys", text)

    def test_the_template_mirror_address_does_not_count(self):
        values = release.settings({}, COMPLETE, {"r2.publicUrl": "https://dl.example.com"})
        self.assertEqual(len(release.setting_problems(values, is_file=lambda path: True)), 1)
        values = release.settings({}, COMPLETE, {"r2.publicUrl": "http://dl.mirror.test"})
        self.assertEqual(len(release.setting_problems(values, is_file=lambda path: True)), 1)


class DocumentTests(unittest.TestCase):
    def test_notes_keep_the_marker_and_its_reason(self):
        self.assertEqual(release.notes_problems(NOTES, "3.6.12"), [])
        self.assertEqual(len(release.notes_problems("### 问题修复\n- **搜索** 一处问题\n", "3.6.12")), 2)
        self.assertEqual(len(release.notes_problems(NOTES.replace("2.1.0", "3.7.0"), "3.6.12")), 1)
        self.assertEqual(len(release.notes_problems("<!-- ysc-min-version: 2.1.0 -->\n<!-- ysc-important: 原因 -->\n", "3.6.12")), 1)

    def test_notes_have_the_form_of_the_release_page(self):
        good = "### 新功能\n- **换弹幕** 播放时可以换。\n\n### 问题修复\n- **搜索** 说明见[文档](https://example.com)。\n<!-- 备注 -->\n### 安装说明\n- **安装包** 直接覆盖。"
        self.assertEqual(release.style_problems(good), [])
        self.assertEqual(release.style_problems("### 新功能\n- **数字** x<b 时可用，a > b 也行。"), [])
        self.assertEqual(release.style_problems("### 新功能\n- **推送** 手机打开 `http://<IP>:9978`。"), [])
        for empty in ("### 新功能", "<!-- 备注 -->", "### 新功能\n### 问题修复\n- **搜索** 好了。", "### 新功能\n- **搜索** 好了。\n### 问题修复"):
            self.assertEqual(len(release.style_problems(empty)), 1, empty)
        for bad in ("## 影视仓 3.8.2\n" + good, good + "\n沿用原签名。", good + "\n- 没有加粗", good + "\n  - **下一层** 不行", good + "\n| 表 | 格 |",
                    good + "\n- **图** ![截图](a.png)", good + "\n- **标签** <b>粗</b>", good + "\n- **标签** <font color='red'>红</font>", good + "\n- **标签** 换行<br/>", good + "\n- **标签** <img src = \"a.png\">", good + "\n### 别的", good + "\n### 新功能", "- **搜索** 前面没有分组"):
            self.assertEqual(len(release.style_problems(bad)), 1, bad)

    def test_the_example_in_the_guide_passes(self):
        guide = (release.ROOT / "docs" / "发布说明.md").read_text(encoding="utf-8")
        example = guide.split("```markdown\n")[1].split("```")[0]
        self.assertEqual(release.notes_problems(example, "3.8.2"), [])

    def test_readme_and_agents_name_the_version(self):
        readme = "## 最近更新\n\n**3.6.12**\n- 一处修复\n\n**3.6.11**\n"
        agents = "- Current version is 3.6.12 / versionCode 125 (tag v3.6.12)."
        self.assertEqual(release.document_problems(readme, agents, "3.6.12", 125), [])
        self.assertEqual(len(release.document_problems(readme, agents, "3.6.13", 126)), 2)
        self.assertEqual(len(release.document_problems("提到 **3.6.12** 的一句话", agents, "3.6.12", 125)), 1)


class PackageTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.directory = pathlib.Path(temporary.name)

    def package(self, name, *dex):
        path = self.directory / name
        with zipfile.ZipFile(path, "w") as archive:
            for index, data in enumerate(dex):
                archive.writestr("classes.dex" if index == 0 else f"classes{index + 1}.dex", data)
            archive.writestr("assets/note.txt", b"https://dl.mirror.test is only mentioned in an asset")
        return path

    def test_addresses_are_looked_for_in_the_code(self):
        addresses = {"mirror": "https://dl.mirror.test", "logs": "https://logs.example.net"}
        both = self.package("both.apk", b"\x00dex\x00https://logs.example.net\x00", b"\x00https://dl.mirror.test/latest.json\x00")
        self.assertEqual(release.missing_addresses(both, addresses), [])
        github_only = self.package("github.apk", b"\x00dex\x00https://logs.example.net\x00https://api.github.com\x00")
        self.assertEqual(release.missing_addresses(github_only, addresses), ["mirror"])
        self.assertEqual(release.missing_addresses(both, {"mirror": ""}), ["mirror"])

    def test_the_signal_library_is_looked_for_by_processor(self):
        path = self.package("signals.apk", b"dex")
        self.assertFalse(release.has_signal_library(path, "arm64-v8a"))
        with zipfile.ZipFile(path, "a") as archive:
            archive.writestr("lib/arm64-v8a/libyscsignals.so", b"elf")
        self.assertTrue(release.has_signal_library(path, "arm64-v8a"))
        self.assertFalse(release.has_signal_library(path, "armeabi-v7a"))

    def test_release_files_must_still_match_the_manifest(self):
        names = release.release_names("3.6.12")
        self.assertEqual(names["arm64-v8a"], "YingShiCang-3.6.12-tv-arm64-v8a.apk")
        self.assertEqual(release.manifest_problems(self.directory, "3.6.12"), [f"没有 {self.directory / 'release-manifest.json'}：先运行 build"])
        packages = []
        for name in names.values():
            (self.directory / name).write_bytes(name.encode())
            packages.append({"file": name, "bytes": len(name), "sha256": release.sha256(self.directory / name)})
        manifest = self.directory / "release-manifest.json"
        manifest.write_text(json.dumps({"versionName": "3.6.12", "packages": packages}), encoding="utf-8")
        self.assertEqual(release.manifest_problems(self.directory, "3.6.12"), [])
        self.assertEqual(len(release.manifest_problems(self.directory, "3.6.13")), 1)
        (self.directory / names["arm64-v8a"]).write_bytes(b"changed after the manifest")
        (self.directory / names["armeabi-v7a"]).unlink()
        self.assertEqual(len(release.manifest_problems(self.directory, "3.6.12")), 2)


class PublishedTests(unittest.TestCase):
    class Result:
        def __init__(self, returncode, stderr=""):
            self.returncode, self.stderr = returncode, stderr

    def test_only_a_clear_answer_counts(self):
        self.assertIs(release.published("3.6.12", run=lambda *a, **k: self.Result(0)), True)
        self.assertIs(release.published("3.6.12", run=lambda *a, **k: self.Result(1, "release not found")), False)
        self.assertIsNone(release.published("3.6.12", run=lambda *a, **k: self.Result(1, "error connecting to api.github.com")))

        def missing(*a, **k):
            raise FileNotFoundError("gh")
        self.assertIsNone(release.published("3.6.12", run=missing))


if __name__ == "__main__":
    unittest.main()
