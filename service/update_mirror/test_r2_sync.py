import datetime
import hashlib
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


if __name__ == "__main__":
    unittest.main()
