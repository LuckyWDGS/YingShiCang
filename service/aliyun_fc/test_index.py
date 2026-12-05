import base64
import datetime
import hashlib
import json
import unittest
import uuid

from index import CAP, Rejected, receive

NOW = datetime.datetime(2026, 10, 20, 8, 30, tzinfo=datetime.timezone.utc)
DEVICE = {"brand": "Xiaomi", "model": "MiBOX4", "android": "9 (SDK 28)"}


class FakeBucket:
    def __init__(self):
        self.objects = {}

    def put_if_absent(self, key, data, headers):
        if key in self.objects:
            return False
        self.objects[key] = (data, {k.lower(): v for k, v in headers.items()})
        return True

    def meta(self, key):
        return self.objects[key][1] if key in self.objects else None

    def count(self, prefix, suffix, limit):
        return min(limit, sum(1 for key in self.objects if key.startswith(prefix) and key.endswith(suffix)))

    def put(self, key, data, headers):
        self.objects[key] = (data, headers)


def event(data, batch=None, digest=None, version="1.0.12", device=None, method="POST", encode=True, auth=None,
          device_id=None):
    headers = {"X-Batch-Id": batch or str(uuid.uuid4()),
               "X-Content-SHA256": digest or hashlib.sha256(data).hexdigest(),
               "X-App-Version": version}
    if device_id is not None:
        headers["X-Device-Id"] = device_id
    if device is not None:
        headers["X-Device-Info"] = base64.urlsafe_b64encode(json.dumps(device).encode()).decode().rstrip("=")
    if auth:
        headers["Authorization"] = auth
    return {"headers": headers, "requestContext": {"http": {"method": method}},
            "isBase64Encoded": encode, "body": base64.b64encode(data).decode() if encode else data.decode()}


class ReceiveTests(unittest.TestCase):
    def setUp(self):
        self.bucket = FakeBucket()

    def test_persists_receipt_and_device_info(self):
        data = b"2026-10-20T00:00:00Z\tapp_start\tok\n"
        request = event(data, device={"brand": "Xiaomi", "model": "MiBOX4", "android": "9 (SDK 28)"},
                        device_id="K7Q2-9MZD")
        receipt = receive(request, self.bucket, now=NOW)
        batch = request["headers"]["X-Batch-Id"]
        self.assertEqual(receipt, {"batchId": batch, "reportId": batch, "deviceId": "K7Q2-9MZD", "persisted": True,
                                   "sha256": hashlib.sha256(data).hexdigest(), "bytes": len(data)})
        key = f"logs/K7Q2-9MZD/2026-10-20/1.0.12_{batch}.log"
        self.assertEqual(self.bucket.objects[key][0], data)
        meta = self.bucket.objects[key][1]
        self.assertEqual(meta["x-oss-meta-device-id"], "K7Q2-9MZD")
        self.assertEqual(meta["x-oss-meta-model"], "Xiaomi MiBOX4")
        self.assertEqual(meta["x-oss-meta-android"], "9 (SDK 28)")
        device = json.loads(self.bucket.objects[key[:-4] + ".device.json"][0])
        self.assertEqual(device["device"]["model"], "MiBOX4")
        self.assertEqual(device["uploadedAt"], "2026-10-20T08:30:00+00:00")
        latest = json.loads(self.bucket.objects["logs/K7Q2-9MZD/device.json"][0])
        self.assertEqual(latest["logKey"], key)

    def test_devices_are_kept_apart_and_old_apps_go_to_unknown(self):
        data = b"event\n"
        receive(event(data, device_id="AAAA-0001"), self.bucket, now=NOW)
        receive(event(data, device_id="BBBB-0002"), self.bucket, now=NOW)
        receive(event(data), self.bucket, now=NOW)
        folders = sorted({key.split("/")[1] for key in self.bucket.objects})
        self.assertEqual(folders, ["AAAA-0001", "BBBB-0002", "_daily", "unknown"])

    def test_plain_text_body_accepted(self):
        data = b"event\n"
        self.assertTrue(receive(event(data, encode=False), self.bucket, now=NOW)["persisted"])

    def test_retry_is_idempotent_and_conflict_rejected(self):
        data = b"event\n"
        batch = str(uuid.uuid4())
        first = receive(event(data, batch=batch), self.bucket, now=NOW)
        self.assertEqual(first, receive(event(data, batch=batch), self.bucket, now=NOW))
        with self.assertRaises(Rejected) as caught:
            receive(event(b"other\n", batch=batch), self.bucket, now=NOW)
        self.assertEqual(caught.exception.status, 409)

    def test_bad_requests_never_stored(self):
        data = b"event\n"
        cases = [event(data, digest="0" * 64), event(data, batch="not-a-uuid"), event(data, version="bad version"),
                 event(data, device_id="../../etc"), event(data, device_id="k7q2-9mzd"),
                 event(b"", digest=hashlib.sha256(b"").hexdigest()), event(data, method="GET")]
        for request in cases:
            with self.assertRaises(Rejected):
                receive(request, self.bucket, now=NOW)
        big = b"x" * (CAP + 1)
        with self.assertRaises(Rejected):
            receive(event(big), self.bucket, now=NOW)
        bad_device = event(data)
        bad_device["headers"]["X-Device-Info"] = "%%%"
        with self.assertRaises(Rejected):
            receive(bad_device, self.bucket, now=NOW)
        self.assertEqual(self.bucket.objects, {})

    def test_optional_token(self):
        data = b"event\n"
        with self.assertRaises(Rejected) as caught:
            receive(event(data), self.bucket, token="secret", now=NOW)
        self.assertEqual(caught.exception.status, 401)
        self.assertTrue(receive(event(data, auth="Bearer secret"), self.bucket, token="secret", now=NOW)["persisted"])


class DailyLimitTests(unittest.TestCase):
    def setUp(self):
        self.bucket = FakeBucket()

    def upload(self, data, device_id="AAAA-0001", batch=None, now=NOW, **limits):
        return receive(event(data, batch=batch, device=DEVICE, device_id=device_id), self.bucket, now=now, **limits)

    def test_a_device_is_refused_past_its_daily_limit_and_other_devices_are_not(self):
        for index in range(3):
            self.upload(b"batch %d\n" % index, device_limit=3)
        before = dict(self.bucket.objects)
        with self.assertRaises(Rejected) as caught:
            self.upload(b"one too many\n", device_limit=3)
        self.assertEqual((caught.exception.status, str(caught.exception)), (429, "Daily limit reached"))
        self.assertEqual(self.bucket.objects, before)
        self.assertTrue(self.upload(b"another device\n", device_id="BBBB-0002", device_limit=3)["persisted"])

    def test_the_limit_is_per_utc_day(self):
        for index in range(3):
            self.upload(b"batch %d\n" % index, device_limit=3)
        tomorrow = NOW + datetime.timedelta(days=1)
        self.assertTrue(self.upload(b"next day\n", now=tomorrow, device_limit=3)["persisted"])

    def test_all_devices_together_are_refused_past_the_daily_limit(self):
        for index in range(4):
            self.upload(b"batch %d\n" % index, device_id="AAAA-000%d" % index, daily_limit=4)
        with self.assertRaises(Rejected) as caught:
            self.upload(b"a fifth device\n", device_id="CCCC-0005", daily_limit=4)
        self.assertEqual(caught.exception.status, 429)
        self.assertFalse(any(key.startswith("logs/CCCC-0005/") for key in self.bucket.objects))

    def test_a_batch_stored_before_the_limit_is_still_confirmed(self):
        batch = str(uuid.uuid4())
        first = self.upload(b"kept\n", batch=batch, device_limit=1)
        self.assertEqual(self.upload(b"kept\n", batch=batch, device_limit=1), first)
        with self.assertRaises(Rejected) as caught:
            self.upload(b"other content\n", batch=batch, device_limit=1)
        self.assertEqual(caught.exception.status, 409)

    def test_a_retry_is_counted_once(self):
        batch = str(uuid.uuid4())
        for _ in range(3):
            self.upload(b"same\n", batch=batch, device_limit=2)
        self.assertEqual(sum(1 for key in self.bucket.objects if key.startswith("logs/_daily/")), 1)
        self.assertTrue(self.upload(b"second batch\n", device_limit=2)["persisted"])

    def test_zero_switches_a_limit_off(self):
        for index in range(5):
            self.upload(b"batch %d\n" % index, device_limit=0, daily_limit=0)
        self.assertEqual(sum(1 for key in self.bucket.objects if key.endswith(".log")), 5)

    def test_a_bucket_that_cannot_be_listed_takes_uploads_as_before(self):
        class Unlistable(FakeBucket):
            def count(self, prefix, suffix, limit):
                raise PermissionError("AccessDenied")
        self.bucket = Unlistable()
        for index in range(3):
            self.assertTrue(self.upload(b"batch %d\n" % index, device_limit=1, daily_limit=1)["persisted"])


if __name__ == "__main__":
    unittest.main()
