import datetime
import email.message
import hashlib
import io
import json
import subprocess
import types
import unittest
import urllib.error

import r2_sync

WEB = "https://github.com/LuckyWDGS/YingShiCang/releases/download/"


def asset(tag, name, size=10, sha="a" * 64, **changes):
    value = {"name": name, "state": "uploaded", "size": size, "digest": "sha256:" + sha,
             "browser_download_url": WEB + tag + "/" + name}
    value.update(changes)
    return value


def release(tag="v3.6.11", assets=None, **changes):
    value = {"tag_name": tag, "draft": False, "prerelease": False,
             "assets": assets if assets is not None else [asset(tag, "release-manifest.json"),
                                                          asset(tag, "YingShiCang-3.6.11-tv-arm64-v8a.apk", 100)]}
    value.update(changes)
    return value


class SignatureTest(unittest.TestCase):
    def test_matches_the_published_s3_get_object_example(self):
        # "Example: GET Object" of the AWS Signature Version 4 documentation for S3.
        when = datetime.datetime(2013, 5, 24, tzinfo=datetime.timezone.utc)
        sent = r2_sync.sign("GET", "examplebucket.s3.amazonaws.com", "/test.txt", {}, {"Range": "bytes=0-9"},
                            hashlib.sha256(b"").hexdigest(), "AKIAIOSFODNN7EXAMPLE",
                            "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY", when, region="us-east-1")
        self.assertEqual("AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/us-east-1/s3/aws4_request,"
                         "SignedHeaders=host;range;x-amz-content-sha256;x-amz-date,"
                         "Signature=f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41",
                         sent["authorization"])
        self.assertEqual("20130524T000000Z", sent["x-amz-date"])

    def test_matches_the_published_s3_list_example_with_a_query(self):
        # "Example: GET Bucket (List Objects)" of the same page: the query string is part of what is signed.
        when = datetime.datetime(2013, 5, 24, tzinfo=datetime.timezone.utc)
        sent = r2_sync.sign("GET", "examplebucket.s3.amazonaws.com", "/", {"max-keys": "2", "prefix": "J"}, {},
                            hashlib.sha256(b"").hexdigest(), "AKIAIOSFODNN7EXAMPLE",
                            "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY", when, region="us-east-1")
        self.assertTrue(sent["authorization"].endswith(
            "Signature=34b48302e7b5fa45bde8084f4b7868a86f0a534bc59db6670ed5711ef69dc6f7"))


class RetryTest(unittest.TestCase):
    def setUp(self):
        self.sleep, self.log = r2_sync.time.sleep, r2_sync.log
        self.waits = []
        r2_sync.time.sleep = self.waits.append
        r2_sync.log = lambda message: None

    def tearDown(self):
        r2_sync.time.sleep, r2_sync.log = self.sleep, self.log

    def failing(self, errors, answer="done"):
        left = list(errors)

        def call():
            if left:
                raise left.pop(0)
            return answer
        return call

    def http(self, code):
        return urllib.error.HTTPError("https://example.invalid/", code, "x", None, None)

    def test_asks_again_after_a_dropped_connection_and_a_server_error(self):
        call = self.failing([urllib.error.URLError("EOF occurred in violation of protocol"), self.http(503), OSError(2, "x")])
        self.assertEqual("done", r2_sync.retrying(call, "x"))
        self.assertEqual([2, 4, 6], self.waits)

    def test_gives_up_after_the_last_attempt(self):
        with self.assertRaises(urllib.error.URLError):
            r2_sync.retrying(self.failing([urllib.error.URLError("x")] * 4), "x")
        self.assertEqual(3, len(self.waits))

    def test_an_answer_such_as_403_or_404_is_final(self):
        for code in (400, 403, 404):
            with self.assertRaises(urllib.error.HTTPError):
                r2_sync.retrying(self.failing([self.http(code)]), "x")
        self.assertEqual([], self.waits)
        self.assertEqual("done", r2_sync.retrying(self.failing([self.http(429)]), "x"))


class ConfigTest(unittest.TestCase):
    TEXT = ("# comment\n\nr2.accountId=" + "0f" * 16 + "\nr2.bucket=ysc-update\n"
            "r2.publicUrl=https://dl.example.com\nr2.accessKeyId=key\nr2.secretAccessKey=secret=with=equals\n")

    def test_reads_the_five_settings(self):
        config = r2_sync.validate_config(r2_sync.parse_properties(self.TEXT))
        self.assertEqual("ysc-update", config["bucket"])
        self.assertEqual("https://dl.example.com/", config["public"])
        self.assertEqual("secret=with=equals", config["secret"])

    def test_names_what_is_missing_without_showing_any_value(self):
        values = r2_sync.parse_properties(self.TEXT.replace("r2.accessKeyId=key", "r2.accessKeyId="))
        with self.assertRaises(r2_sync.MirrorError) as raised:
            r2_sync.validate_config(values)
        self.assertIn("r2.accessKeyId", str(raised.exception))
        self.assertNotIn("secret=with=equals", str(raised.exception))

    def test_refuses_a_plain_http_address_and_an_account_that_is_not_one(self):
        for old, new in (("https://dl.example.com", "http://dl.example.com"), ("0f" * 16, "not-an-account")):
            with self.assertRaises(r2_sync.MirrorError):
                r2_sync.validate_config(r2_sync.parse_properties(self.TEXT.replace(old, new)))


class ReleaseTest(unittest.TestCase):
    def test_takes_the_package_list_and_the_packages(self):
        extra = asset("v3.6.11", "notes.txt")
        tag, wanted = r2_sync.assets_of(release(assets=release()["assets"] + [extra]))
        self.assertEqual("v3.6.11", tag)
        self.assertEqual(["release-manifest.json", "YingShiCang-3.6.11-tv-arm64-v8a.apk"], [item[0] for item in wanted])
        self.assertEqual((WEB + "v3.6.11/release-manifest.json", 10, "a" * 64), wanted[0][1:])

    def test_refuses_what_the_app_would_refuse(self):
        tag = "v3.6.11"
        manifest = asset(tag, "release-manifest.json")
        for bad in (release(draft=True), release(prerelease=True), release(tag="latest"),
                    release(assets=[asset(tag, "a.apk")]),
                    release(assets=[manifest, asset(tag, "a.apk", state="new")]),
                    release(assets=[manifest, asset(tag, "a.apk", digest=None)]),
                    release(assets=[manifest, asset(tag, "a.apk", size=0)]),
                    release(assets=[manifest, asset(tag, "a.apk", browser_download_url="https://evil.example/a.apk")])):
            with self.assertRaises(r2_sync.MirrorError):
                r2_sync.assets_of(bad)


class TokenTest(unittest.TestCase):
    TOKEN = "ghp_" + "a1B2" * 9

    def setUp(self):
        self.ask, self.sleep, self.log, self.found = r2_sync.ask_github, r2_sync.time.sleep, r2_sync.log, r2_sync.github_token
        self.lines, self.asked = [], []
        r2_sync.time.sleep = lambda seconds: None
        r2_sync.log = self.lines.append
        r2_sync.github_token = lambda: None

    def tearDown(self):
        r2_sync.ask_github, r2_sync.time.sleep, r2_sync.log, r2_sync.github_token = self.ask, self.sleep, self.log, self.found

    @staticmethod
    def gh(code, out):
        return lambda *args, **kwargs: types.SimpleNamespace(returncode=code, stdout=out)

    @staticmethod
    def refusal(code, remaining=None):
        headers = email.message.Message()
        if remaining is not None:
            headers["x-ratelimit-remaining"] = remaining
        return urllib.error.HTTPError(r2_sync.API, code, "refused", headers, None)

    def answers(self, *answers):
        left = list(answers)

        def ask(token=None):
            self.asked.append(token)
            answer = left.pop(0)
            if isinstance(answer, Exception):
                raise answer
            return answer
        r2_sync.ask_github = ask

    def test_takes_the_environment_first_then_the_github_cli(self):
        def no_gh(*args, **kwargs):
            raise AssertionError("gh is not asked when the environment has a token")
        self.assertEqual(self.TOKEN, self.found({"GH_TOKEN": self.TOKEN, "GITHUB_TOKEN": "other-token"}, no_gh))
        self.assertEqual(self.TOKEN, self.found({"GITHUB_TOKEN": " " + self.TOKEN + "\n"}, no_gh))
        self.assertEqual(self.TOKEN, self.found({}, self.gh(0, self.TOKEN + "\n")))

    def test_no_token_when_gh_is_missing_signed_out_or_slow(self):
        def missing(*args, **kwargs):
            raise FileNotFoundError("gh")

        def slow(*args, **kwargs):
            raise subprocess.TimeoutExpired("gh", 15)
        self.assertIsNone(self.found({}, missing))
        self.assertIsNone(self.found({}, slow))
        self.assertIsNone(self.found({}, self.gh(1, "")))
        self.assertIsNone(self.found({"GH_TOKEN": ""}, self.gh(0, "")))

    def test_what_could_not_stand_in_a_header_is_not_a_token(self):
        for value in ("two words here", self.TOKEN + "\r\nX-Other: 1", "short", "令牌令牌令牌令牌令牌"):
            self.assertIsNone(self.found({"GH_TOKEN": value}, self.gh(0, value)), value)

    def test_the_release_is_asked_with_the_token(self):
        self.answers(b"{}")
        self.assertEqual(b"{}", r2_sync.fetch_release(self.TOKEN))
        self.assertEqual([self.TOKEN], self.asked)

    def test_a_refused_token_is_left_out_and_never_shown(self):
        self.answers(self.refusal(401), b"{}")
        self.assertEqual(b"{}", r2_sync.fetch_release(self.TOKEN))
        self.assertEqual([self.TOKEN, None], self.asked)
        self.assertIn("HTTP 401", self.lines[0])
        self.assertNotIn(self.TOKEN, "".join(self.lines))

    def test_a_spent_allowance_says_so_and_names_the_token(self):
        self.answers(self.refusal(403, "0"))
        with self.assertRaises(r2_sync.MirrorError) as raised:
            r2_sync.fetch_release()
        self.assertEqual([None], self.asked)
        self.assertIn("额度用完", str(raised.exception))
        self.assertIn("GH_TOKEN", str(raised.exception))

    def test_another_refusal_stays_what_it_was(self):
        self.answers(self.refusal(403))
        with self.assertRaises(urllib.error.HTTPError):
            r2_sync.fetch_release()

    def test_a_token_is_not_carried_to_another_host(self):
        request = r2_sync.urllib.request.Request(r2_sync.API, headers={"Authorization": "Bearer " + self.TOKEN})
        follow = r2_sync.ApiOnly().redirect_request
        self.assertIsNone(follow(request, None, 302, "Found", {}, "https://example.invalid/latest"))
        self.assertIsNone(follow(request, None, 302, "Found", {}, "http://api.github.com/repos/x/y/releases/latest"))
        self.assertIsNotNone(follow(request, None, 301, "Moved", {}, "https://api.github.com/repositories/1/releases/latest"))


class MirrorTest(unittest.TestCase):
    def test_files_sit_where_the_app_looks_for_them(self):
        # UpdateMirror.assetUrl: <base>download/<tag>/<file>
        self.assertEqual("download/v3.6.11/release-manifest.json", r2_sync.object_key("v3.6.11", "release-manifest.json"))

    def test_keeps_the_two_newest_versions_and_the_one_just_published(self):
        keys = ["latest.json", "download/v3.6.9/a.apk", "download/v3.6.10/a.apk", "download/v3.6.10/release-manifest.json",
                "download/v3.6.11/a.apk", "download/v3.10.0/a.apk", "download/other/file", "notes/readme.txt"]
        self.assertEqual(["download/v3.6.10/a.apk", "download/v3.6.10/release-manifest.json", "download/v3.6.9/a.apk"],
                         r2_sync.stale_keys(keys, "v3.6.11"))
        # Republishing an older tag never removes its own files.
        self.assertNotIn("download/v3.6.9/a.apk", r2_sync.stale_keys(keys, "v3.6.9"))

    def test_reads_a_listing_and_its_continuation(self):
        xml = (b'<?xml version="1.0" encoding="UTF-8"?><ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">'
               b"<Name>b</Name><Contents><Key>latest.json</Key><Size>1</Size></Contents>"
               b"<Contents><Key>download/v3.6.11/a.apk</Key><Size>2</Size></Contents>"
               b"<IsTruncated>true</IsTruncated><NextContinuationToken>next</NextContinuationToken></ListBucketResult>")
        self.assertEqual((["latest.json", "download/v3.6.11/a.apk"], "next"), r2_sync.parse_listing(xml))
        last = xml.replace(b"true", b"false").replace(b"<NextContinuationToken>next</NextContinuationToken>", b"")
        self.assertEqual((["latest.json", "download/v3.6.11/a.apk"], None), r2_sync.parse_listing(last))


ADDRESS = "https://dl.example.com/"


class Answer(io.BytesIO):
    """An open response: the body and the length it declares."""

    def __init__(self, body, declared=None):
        super().__init__(body)
        self.headers = email.message.Message()
        self.headers["Content-Length"] = str(len(body) if declared is None else declared)


class Edge:
    """The public address as Cloudflare serves it (seen on 2026-12-22): a 404 for a package goes to every GET for
    three minutes, whatever is in the bucket by then. The clock is moved on by the script's own pauses."""

    def __init__(self, life=180):
        self.life, self.now, self.objects, self.missing, self.asked = life, 0, {}, {}, []

    def sleep(self, seconds):
        self.now += seconds

    def get(self, url, headers=None, timeout=60):
        key = url.removeprefix(ADDRESS)
        self.asked.append(key)
        cached = self.now < self.missing.get(key, 0)
        if key in self.objects and not cached:
            return self.objects[key] if isinstance(self.objects[key], Answer) else Answer(self.objects[key])
        if key.endswith(".apk") and not cached:
            self.missing[key] = self.now + self.life
        answer = email.message.Message()
        answer["cf-cache-status"] = "HIT" if cached else "MISS"
        raise urllib.error.HTTPError(url, 404, "Not Found", answer, None)

    def device(self, key):
        """What a device that asks for the file now is given: True for the file, False for a 404."""
        try:
            return bool(self.get(ADDRESS + key).read())
        except urllib.error.HTTPError:
            return False


class Store:
    """The bucket behind the edge, in the place of r2_sync.Bucket. An upload takes half a minute."""

    def __init__(self, edge, files):
        self.edge, self.files, self.known, self.puts, self.deleted = edge, files, {}, [], []

    def __call__(self, config):
        return self

    def head(self, key):
        return self.known.get(key)

    def put(self, key, source, size, sha, content_type, cache):
        self.edge.sleep(30)
        self.edge.objects[key] = source if isinstance(source, bytes) else self.files[source]
        self.known[key] = (size, sha)
        self.puts.append(key)

    def delete(self, key):
        self.deleted.append(key)

    def keys(self, prefix=""):
        return [key for key in self.edge.objects if key.startswith(prefix)]


class PublicAddressTest(unittest.TestCase):
    TAG, PACKAGE = "v3.7.8", "YingShiCang-3.7.8-tv-armeabi-v7a.apk"
    FILES = {"release-manifest.json": b'{"schemaVersion": 1}', PACKAGE: b"package" * 1000}
    KEY = "download/v3.7.8/" + PACKAGE

    def setUp(self):
        self.edge, self.lines = Edge(), []
        self.store = Store(self.edge, self.FILES)
        self.raw = json.dumps(release(self.TAG, [asset(self.TAG, name, len(body), hashlib.sha256(body).hexdigest())
                                                 for name, body in self.FILES.items()])).encode()
        self.config = {"public": ADDRESS}
        changes = {"request": self.edge.get, "Bucket": self.store, "log": self.lines.append,
                   "fetch_release": lambda: self.raw, "local_copy": lambda tag, name, size, sha: name}
        self.before = {name: getattr(r2_sync, name) for name in changes}
        for name, value in changes.items():
            setattr(r2_sync, name, value)
        self.pause, r2_sync.time.sleep = r2_sync.time.sleep, self.edge.sleep

    def tearDown(self):
        r2_sync.time.sleep = self.pause
        for name, value in self.before.items():
            setattr(r2_sync, name, value)

    def fault(self, patience=0):
        tag, wanted = r2_sync.assets_of(json.loads(self.raw))
        return r2_sync.public_fault(self.config, tag, wanted, patience)

    def publish(self, **changes):
        """The files in the bucket, but for those given with another content."""
        for name, body in {**self.FILES, **changes}.items():
            self.edge.objects["download/v3.7.8/" + name] = body

    def test_a_package_asked_for_before_it_was_up_is_waited_for_before_the_app_is_told(self):
        # 3.7.8, 2026-12-22: GitHub had published it, a device asked the mirror, the copy came two minutes later.
        self.assertFalse(self.edge.device(self.KEY))
        r2_sync.sync(self.config)
        self.assertEqual("latest.json", self.store.puts[-1])
        self.assertEqual(180 + 30, self.edge.now, "latest.json is uploaded as soon as the 404 has gone")
        self.assertTrue(self.edge.device(self.KEY))
        self.assertEqual(1, sum("等它过期" in line for line in self.lines), self.lines)
        self.assertIn("公开地址核对通过", self.lines[-1])

    def test_without_such_a_404_nothing_is_waited_for(self):
        r2_sync.sync(self.config)
        self.assertEqual(3 * 30, self.edge.now, "three uploads and no pause")
        self.assertEqual(["release-manifest.json", self.PACKAGE, "latest.json"],
                         [key.rsplit("/", 1)[-1] for key in self.edge.asked], "each file once, latest.json last")

    def test_a_404_that_stays_keeps_the_app_on_the_release_it_knows(self):
        self.edge.life = 100_000
        self.edge.objects["download/v3.7.1/old.apk"] = b"old"
        self.assertFalse(self.edge.device(self.KEY))
        with self.assertRaises(r2_sync.MirrorError) as raised:
            r2_sync.sync(self.config)
        self.assertIn(self.PACKAGE, str(raised.exception))
        self.assertIn("latest.json 未更新", str(raised.exception))
        self.assertNotIn("latest.json", self.store.puts)
        self.assertEqual([], self.store.deleted)
        self.assertLessEqual(self.edge.now, 2 * 30 + r2_sync.MISSING_PATIENCE)

    def test_a_404_from_the_bucket_itself_is_not_waited_for(self):
        # The address leads to another bucket: no time will mend that.
        self.assertIn("HTTP 404", self.fault(r2_sync.MISSING_PATIENCE))
        self.assertEqual(0, self.edge.now)

    def test_another_file_under_the_name_is_a_fault_at_once(self):
        body = self.FILES[self.PACKAGE]
        for other, said in ((body[:-1] + b"X", "SHA-256"), (body + b"X", str(len(body) + 1)),
                            (Answer(body + b"X", len(body)), "SHA-256")):
            self.publish(**{self.PACKAGE: other})
            fault = self.fault(r2_sync.MISSING_PATIENCE)
            self.assertIn(self.PACKAGE, fault)
            self.assertIn(said, fault)
        self.assertEqual(0, self.edge.now)

    def test_a_file_cut_off_on_the_way_is_asked_for_again(self):
        self.publish()
        whole, left = self.edge.get, [Answer(self.FILES[self.PACKAGE][:100], len(self.FILES[self.PACKAGE]))]
        r2_sync.request = lambda url, **kwargs: left.pop() if left and url.endswith(".apk") else whole(url)
        self.assertEqual("", self.fault())
        self.assertEqual(([], 2), (left, self.edge.now))

    def test_the_read_only_check_looks_at_the_files_too_and_does_not_wait(self):
        self.publish()
        self.edge.objects["latest.json"] = self.raw
        r2_sync.check(self.config)
        self.assertIn(self.KEY, self.edge.asked)
        del self.edge.objects[self.KEY]
        self.edge.device(self.KEY)
        self.publish()
        with self.assertRaises(r2_sync.MirrorError) as raised:
            r2_sync.check(self.config)
        self.assertIn("3 分钟", str(raised.exception))
        self.assertEqual((0, []), (self.edge.now, self.store.puts))

    def test_the_read_only_check_leaves_the_files_of_an_older_release_alone(self):
        self.edge.objects["latest.json"] = json.dumps({"tag_name": "v3.7.7"}).encode()
        r2_sync.check(self.config)
        self.assertEqual(["latest.json"], self.edge.asked)
        self.assertIn("镜像需要同步", self.lines[-1])


if __name__ == "__main__":
    unittest.main()
