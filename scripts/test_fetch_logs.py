import unittest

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


if __name__ == "__main__":
    unittest.main()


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
