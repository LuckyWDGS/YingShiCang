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
