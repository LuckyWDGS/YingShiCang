import base64
import contextlib
import gzip
import http.client
import io
import json
import pathlib
import tempfile
import unittest
import urllib.error
from unittest import mock

import fetch_logs


class Store:
    def __init__(self, name):
        self.name = name
        self.label = name


R2, OSS = Store("r2"), Store("aliyun")


def row(store, device, version, day="2026-12-17", batch="0f8fad5b-d9cb-469f-a165-70867728950e"):
    return {"store": store, "device": device, "version": version, "day": day, "batch": batch, "key": f"logs/{device}/{day}/{version}_{batch}.log"}


def facts(**upload):
    return {"device": {"brand": "Xiaomi", "model": "MiTV", "android": "9 (SDK 28)", "app": "3.7.5 (131) leanback", "upload": upload}}


class RoutesTest(unittest.TestCase):
    def test_uploads_that_fell_back_are_told_apart_from_those_r2_took(self):
        rows = [row(R2, "AAAA-AAAA", "3.7.5"), row(R2, "AAAA-AAAA", "3.7.5"),
                row(OSS, "BBBB-BBBB", "3.7.5"), row(OSS, "BBBB-BBBB", "3.7.5"), row(R2, "BBBB-BBBB", "3.7.5"),
                row(OSS, "CCCC-CCCC", "3.7.6"),
                row(OSS, "DDDD-DDDD", "3.7.4"), row(OSS, "EEEE-EEEE", "3.7.5", day="2026-11-01")]
        profiles = {"BBBB-BBBB": facts(to="aliyun", **{"from": "r2"}, why="tls", by="manual"),
                    "CCCC-CCCC": facts(to="aliyun", by="auto:crash")}
        devices, old, private = fetch_logs.routes(rows, lambda r: profiles.get(r["device"]), "2026-12-03")
        self.assertEqual({"AAAA-AAAA", "BBBB-BBBB"}, set(devices))
        self.assertEqual((2, {}), (devices["AAAA-AAAA"]["r2"], devices["AAAA-AAAA"]["fallback"]))
        self.assertEqual((1, {"tls": 2}), (devices["BBBB-BBBB"]["r2"], devices["BBBB-BBBB"]["fallback"]))
        # A build with no R2 address (a private build) is not an R2 failure.
        self.assertEqual({"CCCC-CCCC"}, private)
        self.assertEqual({"DDDD-DDDD"}, old)

    def test_versions_compare_as_numbers(self):
        self.assertGreater(fetch_logs.version_of("3.7.10"), fetch_logs.version_of("3.7.9"))
        self.assertGreater(fetch_logs.version_of("3.7.5"), fetch_logs.R2_AFTER)
        self.assertFalse(fetch_logs.version_of("3.7.4") > fetch_logs.R2_AFTER)
        self.assertEqual((0,), fetch_logs.version_of("dev"))


class ListingTest(unittest.TestCase):
    def test_keys_sizes_times_and_the_next_page(self):
        xml = (b'<?xml version="1.0"?><ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">'
               b'<IsTruncated>true</IsTruncated><NextContinuationToken>abc</NextContinuationToken>'
               b'<Contents><Key>logs/K7Q2-9MZD/2026-12-17/3.7.5_x.log</Key><Size>1234</Size>'
               b'<LastModified>2026-12-17T08:00:00.000Z</LastModified></Contents></ListBucketResult>')
        items, token = fetch_logs.parse_listing(xml)
        self.assertEqual("abc", token)
        self.assertEqual(("logs/K7Q2-9MZD/2026-12-17/3.7.5_x.log", 1234, 1797494400.0), items[0])


# The app's ConfigFactsTest has the same configuration and the same mark: the two must stay alike.
CONFIG = """{"spider":"./spider.jar;md5;x","sites":[
{"key":"drpy_js","name":"A","type":3,"api":"./js/drpy2.min.js?v=2","searchable":0},
{"key":"csp_Wo","type":3,"api":"csp_WoGG","ext":"secret"},
{"key":"\U0001F431","type":3,"api":"csp_Cat","jar":"./other.jar"},
{"key":"\uFF21","type":3,"api":"https://example.com/py/a.py"},
{"key":"影视","type":1,"api":"https://example.com/api.php/provide/vod/"},
{"key":7,"api":"https://example.com/xml?ac=list"},
{"key":"csp_Wo","type":3,"api":"csp_Again"},{"name":"no key"},null]}"""
MARK = "6542e2cecc3eee09"


class MarkTest(unittest.TestCase):
    def test_the_mark_is_the_one_the_app_makes(self):
        self.assertEqual(MARK, fetch_logs.mark(fetch_logs.configuration(CONFIG)))
        self.assertNotEqual(MARK, fetch_logs.mark(fetch_logs.configuration(CONFIG.replace("csp_WoGG", "csp_WoGo"))))

    def test_only_what_the_app_trims_is_trimmed(self):
        def of(api):
            return fetch_logs.mark({"sites": [{"key": "a", "api": api}]})
        self.assertEqual(of("csp_A"), of(" csp_A\t"))
        self.assertNotEqual(of("csp_A"), of("csp_A\u3000"))

    def test_a_configuration_is_read_as_the_app_reads_it(self):
        loose = "\ufeff// a comment\n" + CONFIG.replace('"sites":[', '"note":"https://a, ]//x",/* two\nlines */"sites":[\n//{"key":"off","api":"csp_Off"},').replace("null]}", "],}")
        self.assertEqual(MARK, fetch_logs.mark(fetch_logs.configuration(loose)))
        packed = "// \u5929AbCd1234**" + base64.b64encode(CONFIG.encode("utf-8")).decode("ascii")
        self.assertEqual(MARK, fetch_logs.mark(fetch_logs.configuration(packed)))

    def test_what_is_no_configuration_says_so(self):
        for text, words in (("2423ab", "加密"), ('{"urls":[]}', "目录"), ("<html>", "JSON")):
            with self.assertRaisesRegex(ValueError, words):
                fetch_logs.configuration(text)

    def test_an_address_is_only_read_when_that_is_asked_for(self):
        with mock.patch("urllib.request.urlopen", side_effect=AssertionError("asked the network")):
            with self.assertRaises(SystemExit):
                fetch_logs.configuration_text("https://example.com/tv.json", False)
            with tempfile.TemporaryDirectory() as folder:
                path = pathlib.Path(folder) / "tv.json"
                path.write_text(CONFIG, encoding="utf-8")
                self.assertEqual(CONFIG, fetch_logs.configuration_text(str(path), False))


    def test_why_an_address_could_not_be_read_is_told_without_it(self):
        address = "https://example.com/private/tv.json"
        for error, words in ((http.client.InvalidURL(f"URL can't contain control characters. '{address}'"), "InvalidURL"),
                             (urllib.error.HTTPError(address, 404, address, {}, None), "HTTPError（HTTP 404）"),
                             (urllib.error.URLError(ConnectionRefusedError(address)), "ConnectionRefusedError"),
                             (ValueError(address), "ValueError")):
            with mock.patch("urllib.request.urlopen", side_effect=error), self.assertRaises(SystemExit) as ended:
                fetch_logs.configuration_text(address, True)
            self.assertIn(words, ended.exception.code)
            self.assertNotIn("example", ended.exception.code)
        with self.assertRaises(SystemExit) as ended:
            fetch_logs.configuration_text("example.com/private/tv.json", True)
        self.assertNotIn("example", ended.exception.code)


ADDRESS = "http://www.天天影视.com/tv.json"
LOG = ("2026-12-26T00:00:00Z\tapp_start\t3.8.2/137\n"
       f"2026-12-26T00:00:01Z\tconfig_address\turl={ADDRESS}\n")


class ConfigCommandTest(unittest.TestCase):
    def row(self, device="AAAA-AAAA", modified=0.0, version="3.8.2", log=LOG):
        store = Store("r2")
        store.read = lambda key: gzip.compress(log.encode("utf-8"))
        return dict(row(store, device, version), modified=modified)

    def info(self, config, **upload):
        return {"device": {"config": config, "upload": dict({"to": "r2", "by": "manual"}, **upload)}}

    def test_the_address_is_shown_only_when_asked_for(self):
        info = self.info({"cfg": MARK, "sites": "6 t3=4", "load": f"ok cfg={MARK} from=saved"}, address="attached")
        hidden = "\n".join(fetch_logs.report_facts(self.row(), info))
        self.assertIn(MARK, hidden)
        self.assertIn("--show-address", hidden)
        self.assertNotIn("天天影视", hidden)
        self.assertIn(ADDRESS, "\n".join(fetch_logs.report_facts(self.row(), info, True)))

    def test_why_there_is_no_address(self):
        for by in ("manual", "auto:crash"):
            kept = "\n".join(fetch_logs.report_facts(self.row(), self.info({"cfg": MARK}, address="kept:query", by=by), True))
            self.assertIn("没有附，地址不适合外传（query）", kept)
            self.assertNotIn(ADDRESS, kept)
        automatic = "\n".join(fetch_logs.report_facts(self.row(), self.info({"before": f"cut cfg={MARK} step=plugin"}, by="auto:crash"), True))
        self.assertIn("自动（crash）", automatic)
        self.assertIn(f"cut cfg={MARK} step=plugin", automatic)
        self.assertNotIn("配置地址", automatic)
        self.assertIn("还没有配置情况", "\n".join(fetch_logs.report_facts(self.row(version="3.8.1"), {"device": {}}, True)))

    def test_an_upload_cannot_send_the_terminal_orders(self):
        info = self.info({"cfg": "\x1b[2J"}, address="attached")
        shown = "\n".join(fetch_logs.report_facts(self.row(log=f"x\tconfig_address\turl=http://a\x1b]0;b\x07\n"), info, True))
        self.assertNotIn("\x1b", shown)
        self.assertNotIn("\x07", shown)

    def test_an_address_in_the_facts_is_not_shown(self):
        """Nothing but the app's own code keeps one out of them, and an upload can come from anywhere."""
        for value in ("failed https://example.com/tv.json stage=fetch", "failed example.com stage=fetch", "failed example.com/tv.json stage=fetch", "failed 天天影视.com stage=fetch",
                      "failed 10.0.0.8 stage=fetch", "failed me@example stage=fetch", "failed nas:5000 stage=fetch", "failed nas/tv.json stage=fetch", "failed url=//example.com/a stage=fetch"):
            info = self.info({"cfg": MARK, "load": value}, by="auto:" + value)
            told = "\n".join(fetch_logs.report_facts(self.row(), info, True))
            self.assertIn("这次启动的加载：failed [hidden] stage=fetch", told)
            self.assertIn("自动（failed [hidden] stage=fetch）", told)
            with contextlib.redirect_stdout(io.StringIO()) as out:
                fetch_logs.print_users(fetch_logs.users_of([self.row()], MARK, lambda row: info), MARK)
            self.assertIn("加载 failed [hidden] stage=fetch", out.getvalue())
        same = "failed cfg=0123456789abcdef kind=http_404 stage=line_fetch"
        self.assertEqual(same, fetch_logs.printable(same))
        self.assertEqual("6 t0=1 t3=4 searchable=5 js=1 py=1 jar=2 packages=2", fetch_logs.printable("6 t0=1 t3=4 searchable=5 js=1 py=1 jar=2 packages=2"))
        self.assertEqual("3.8.2", fetch_logs.printable("3.8.2"))

    def test_an_address_in_any_other_field_is_not_shown(self):
        info = {"device": {"brand": "Xiaomi", "model": "https://example.com/tv.json", "android": "9 (SDK 28)", "app": "3.7.5 (131) leanback",
                           "upload": {"from": "r2", "why": "http://example.com/k", "to": "aliyun"}}}
        self.assertEqual(("Xiaomi [hidden]", "9 (SDK 28)", "3.7.5 (131) leanback"), fetch_logs.describe(info))
        with contextlib.redirect_stdout(io.StringIO()) as out, mock.patch.object(fetch_logs, "read_json", return_value=info):
            fetch_logs.show([dict(self.row(), size=1024)])
            fetch_logs.print_routes(*fetch_logs.routes([dict(self.row(), store=Store("aliyun"), day="2026-12-26")], lambda row: info, "2026-12-20"), "2026-12-20")
        self.assertIn("[hidden]", out.getvalue())
        self.assertNotIn("example", out.getvalue())
        with contextlib.redirect_stdout(io.StringIO()) as out, mock.patch.object(fetch_logs, "read_json", return_value={"device": {}}):
            fetch_logs.show([dict(self.row(version="tv.example.com"), size=1024)])
        self.assertIn("App [hidden]", out.getvalue())
        self.assertNotIn("example", out.getvalue())

    def test_the_address_is_hidden_wherever_it_stands(self):
        for log in (LOG + "2026-12-26T00:00:02Z\tapp_start\tx\n", LOG[:-1],
                    # The device's log broke off inside a line, and the address was written behind it.
                    f"2026-12-26T00:00:00Z\tapp_sta2026-12-26T00:00:01Z\tconfig_address\turl={ADDRESS}\n", f"a\tb\tc\td config_address url={ADDRESS}",
                    f"x\tconfig_address\turl=http://example.com/old\n{LOG}"):
            self.assertEqual(ADDRESS, fetch_logs.address_in(log))
            kept = fetch_logs.without_address(log.encode("utf-8")).decode("utf-8")
            self.assertNotIn("http", kept)
            self.assertIn("config_address\turl=[hidden]", kept)
            self.assertEqual(log.count("\n"), kept.count("\n"))

    def test_the_address_is_the_last_line_and_a_downloaded_log_is_without_it(self):
        self.assertEqual(ADDRESS, fetch_logs.address_in(LOG))
        self.assertIsNone(fetch_logs.address_in(LOG.splitlines()[0] + "\nx\tconfig_address_kept\twhy=query\n"))
        kept = fetch_logs.without_address(LOG.encode("utf-8")).decode("utf-8")
        self.assertEqual(LOG.replace(ADDRESS, "[hidden]"), kept)
        odd = b"a\tb\xff\n"
        self.assertEqual(odd, fetch_logs.without_address(odd))
        with tempfile.TemporaryDirectory() as folder, mock.patch.object(fetch_logs, "OUT", pathlib.Path(folder)), mock.patch("builtins.print"):
            fetch_logs.download(dict(self.row(), size=1, info={"device": {}}))
            files = [path for path in pathlib.Path(folder).rglob("*.log")]
            self.assertEqual([LOG.replace(ADDRESS, "[hidden]")], [path.read_bytes().decode("utf-8") for path in files])

    def test_the_devices_that_use_a_configuration(self):
        facts = {1: {"cfg": MARK, "load": "ok"}, 2: {"cfg": "0" * 16}, 3: {"cfg": MARK}, 4: {"cfg": "0" * 16, "before": f"cut cfg={MARK} step=plugin"}, 5: {"cfg": "0" * 16},
                 7: {"paused": "yes", "before": f"cut cfg={MARK} step=plugin"}, 8: {"cfg": "0" * 16, "load": f"failed cfg={MARK} kind=dns stage=fetch"},
                 9: {"load": f"failed cfg={MARK} kind=tls stage=fetch"}, 10: {"load": f"failed cfg={'0' * 16} kind=dns stage=fetch", "before": f"ok cfg={MARK} from=saved"},
                 11: {"before": f"ok cfg={MARK} from=saved"}, 13: {"cfg": MARK, "load": "ok"}}
        rows = [self.row("AAAA-AAAA", 1), self.row("BBBB-BBBB", 2), self.row("BBBB-BBBB", 3), self.row("CCCC-CCCC", 4), self.row("DDDD-DDDD", 5), self.row("EEEE-EEEE", 6), self.row("FFFF-FFFF", 7), self.row("GGGG-GGGG", 8),
                self.row("HHHH-HHHH", 9), self.row("JJJJ-JJJJ", 10), self.row("KKKK-KKKK", 11),
                self.row("LLLL-LLLL", 12), self.row("LLLL-LLLL", 13), self.row("MMMM-MMMM", 14, version="3.7.7"), self.row("MMMM-MMMM", 13)]
        found = fetch_logs.users_of(rows, MARK, lambda r: self.info(facts[r["modified"]]) if r["modified"] in facts else None)
        # C went on to another one after the cut-off load, G tried this one and kept its own. F and H hold nothing, and this
        # is what they tried last; J tried another since. K has not loaded any, and the one before went well.
        # The newest upload of L does not say what it has, M went back to a build that never does.
        self.assertEqual({"AAAA-AAAA": "held", "BBBB-BBBB": "other", "CCCC-CCCC": "other", "FFFF-FFFF": "tried", "GGGG-GGGG": "other", "HHHH-HHHH": "tried", "JJJJ-JJJJ": "other",
                          "KKKK-KKKK": "other", "LLLL-LLLL": "untold", "MMMM-MMMM": "untold"}, {device: entry["now"] for device, entry in found.items()})
        self.assertEqual(3, found["BBBB-BBBB"]["row"]["modified"])
        with contextlib.redirect_stdout(io.StringIO()) as out:
            fetch_logs.print_users(found, MARK)
        lines = out.getvalue().splitlines()
        self.assertIn("最近一次上传还在用", lines[1])
        self.assertIn("最近一次上传没有在用", lines[2])
        self.assertIn("最近一次加载的是它，没有载入成功", lines[4])
        self.assertIn("可能是同一份", lines[-1])
        self.assertEqual(len(found) + 2, len(lines))


class RetraceInputTest(unittest.TestCase):
    def test_crashes_and_read_anrs_become_stack_traces(self):
        crash = "2026-12-19T23:42:01.555Z\tuncaught\tjava.lang.IllegalStateException: x at a.b(r8-map-id-1:3) | caused by java.io.IOException: y at c.d(r8-map-id-1:4)"
        anr = ("2026-12-21T01:00:00.000Z\tanr_trace\tkind=Input_dispatching_timed_out state=Blocked at a.b(r8-map-id-1:3)"
               " | waits=com.example.Store holder=Native at c.d(r8-map-id-1:4)")
        self.assertTrue(fetch_logs.traced(crash))
        self.assertTrue(fetch_logs.traced(anr))
        self.assertFalse(fetch_logs.traced("2026-12-21T01:00:00.000Z\tanr_trace\tnone"))
        self.assertFalse(fetch_logs.traced("2026-12-21T01:00:00.000Z\tanr_trace\tunreadable IOException"))
        self.assertFalse(fetch_logs.traced("2026-12-21T01:00:00.000Z\tcrash_context\treason=6 idle=1ms"))
        self.assertEqual(fetch_logs.expand(crash),
                         "# 2026-12-19T23:42:01.555Z\njava.lang.IllegalStateException: x\n\tat a.b(r8-map-id-1:3)\n"
                         "Caused by: java.io.IOException: y\n\tat c.d(r8-map-id-1:4)\n")
        self.assertEqual(fetch_logs.expand(anr),
                         "# 2026-12-21T01:00:00.000Z ANR\nkind=Input_dispatching_timed_out state=Blocked\n\tat a.b(r8-map-id-1:3)\n"
                         "waits=com.example.Store\nholder=Native\n\tat c.d(r8-map-id-1:4)\n")
        # After 3.8.0: what MPV's own threads were doing follows (user 2026-12-24).
        mpv = ("2026-12-24T01:00:00.000Z\tanr_trace\tkind=Input_dispatching_timed_out state=Native at a.b(r8-map-id-1:3)"
               " | mpv Thread-18=Native native=libc.so!syscall;libmpv.so+1a2b3c at android.media.MediaCodec.native_stop(Native method)"
               " | mpv curl=S native=libc.so!__ppoll")
        self.assertEqual(fetch_logs.expand(mpv),
                         "# 2026-12-24T01:00:00.000Z ANR\nkind=Input_dispatching_timed_out state=Native\n\tat a.b(r8-map-id-1:3)\n"
                         "mpv Thread-18=Native native=libc.so!syscall;libmpv.so+1a2b3c\n\tat android.media.MediaCodec.native_stop(Native method)\n"
                         "mpv curl=S native=libc.so!__ppoll\n")


if __name__ == "__main__":
    unittest.main()
