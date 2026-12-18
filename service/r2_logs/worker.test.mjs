// node --test service/r2_logs/worker.test.mjs (scripts/check.py runs it)
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { test } from "node:test";
import worker, { receive, Rejected } from "./worker.mjs";

const BATCH = "0f8fad5b-d9cb-469f-a165-70867728950e";
const OTHER = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
const NOW = new Date("2026-12-17T08:00:00Z");

/** The R2 binding's head/put/list over a Map; `broken` makes list fail like a bucket that may not be listed. */
class FakeBucket {
  constructor() { this.objects = new Map(); this.broken = false; }
  async head(key) { const o = this.objects.get(key); return o ? { key, size: o.data.length, customMetadata: o.customMetadata } : null; }
  async put(key, value, options = {}) {
    const data = typeof value === "string" ? new TextEncoder().encode(value) : value;
    this.objects.set(key, { data, customMetadata: options.customMetadata || {}, httpMetadata: options.httpMetadata || {} });
  }
  async list({ prefix, cursor, limit }) {
    if (this.broken) throw new Error("no list");
    const keys = [...this.objects.keys()].filter((k) => k.startsWith(prefix)).sort();
    const start = cursor ? Number(cursor) : 0;
    const page = keys.slice(start, start + Math.min(limit, 2));
    const more = start + page.length < keys.length;
    return { objects: page.map((key) => ({ key })), truncated: more, cursor: more ? String(start + page.length) : undefined };
  }
  text(key) { return new TextDecoder().decode(this.objects.get(key).data); }
}

function upload(body = "log line\n", headers = {}, batch = BATCH) {
  const data = new TextEncoder().encode(body);
  return new Request("https://logs.example/upload", {
    method: "POST", body: data,
    headers: { "X-Batch-Id": batch, "X-Content-SHA256": createHash("sha256").update(data).digest("hex"),
      "X-App-Version": "3.7.5", "X-Device-Id": "K7Q2-9MZD", ...headers },
  });
}

const facts = (value) => Buffer.from(JSON.stringify(value)).toString("base64url");

test("stores the batch and answers the receipt with the device facts", async () => {
  const bucket = new FakeBucket();
  const info = facts({ brand: "Xiaomi", model: "MiTV", android: "9 (SDK 28)", upload: { to: "r2", by: "manual" } });
  const receipt = await receive(upload("abc", { "X-Device-Info": info }), bucket, { now: NOW });
  assert.deepEqual(receipt, { batchId: BATCH, reportId: BATCH, deviceId: "K7Q2-9MZD", persisted: true,
    sha256: createHash("sha256").update("abc").digest("hex"), bytes: 3 });
  const key = `logs/K7Q2-9MZD/2026-12-17/3.7.5_${BATCH}.log`;
  assert.equal(bucket.text(key), "abc");
  assert.equal(bucket.objects.get(key).customMetadata.model, "Xiaomi MiTV");
  assert.ok(bucket.objects.has(`logs/_daily/2026-12-17/${BATCH}`));
  const profile = JSON.parse(bucket.text(`logs/K7Q2-9MZD/2026-12-17/3.7.5_${BATCH}.device.json`));
  assert.equal(profile.device.upload.to, "r2");
  assert.equal(profile.uploadedAt, "2026-12-17T08:00:00+00:00");
  assert.equal(JSON.parse(bucket.text("logs/K7Q2-9MZD/device.json")).logKey, key);
});

test("a retry is confirmed and a different batch under the same id is refused", async () => {
  const bucket = new FakeBucket();
  await receive(upload("abc"), bucket, { now: NOW });
  assert.equal((await receive(upload("abc"), bucket, { now: NOW })).persisted, true);
  await assert.rejects(receive(upload("abd"), bucket, { now: NOW }), (e) => e instanceof Rejected && e.status === 409);
  assert.equal([...bucket.objects.keys()].filter((k) => k.startsWith("logs/_daily/")).length, 1);
});

test("bad requests are never stored", async () => {
  const bucket = new FakeBucket();
  const cases = [
    [upload("abc", { "X-Content-SHA256": "0".repeat(64) }), 400, "Checksum mismatch"],
    [upload("abc", { "X-Batch-Id": "../../x" }), 400, "Invalid batch metadata"],
    [upload("abc", { "X-Device-Id": "k7q2/../x" }), 400, "Invalid device id"],
    [upload("abc", { "X-Device-Info": "not json" }), 400, "Invalid device info"],
    [upload("abc", { "X-Device-Info": facts([1, 2]) }), 400, "Invalid device info"],
    [upload(""), 400, "Invalid log size"],
    [new Request("https://logs.example/upload"), 405, "POST only"],
  ];
  for (const [request, status, message] of cases) {
    await assert.rejects(receive(request, bucket, { now: NOW }), (e) => e.status === status && e.message === message);
  }
  assert.equal(bucket.objects.size, 0);
});

test("the token, when set, is required", async () => {
  const bucket = new FakeBucket();
  await assert.rejects(receive(upload(), bucket, { token: "s3cret", now: NOW }), (e) => e.status === 401);
  const ok = await receive(upload("x", { Authorization: "Bearer s3cret" }), bucket, { token: "s3cret", now: NOW });
  assert.equal(ok.persisted, true);
});

test("a device past its daily limit is refused, its stored batch still confirmed, other devices taken", async () => {
  const bucket = new FakeBucket();
  await receive(upload("one"), bucket, { now: NOW, deviceLimit: 1 });
  await assert.rejects(receive(upload("two", {}, OTHER), bucket, { now: NOW, deviceLimit: 1 }), (e) => e.status === 429);
  assert.equal((await receive(upload("one"), bucket, { now: NOW, deviceLimit: 1 })).persisted, true);
  const other = await receive(upload("two", { "X-Device-Id": "AAAA-BBBB" }, OTHER), bucket, { now: NOW, deviceLimit: 1 });
  assert.equal(other.deviceId, "AAAA-BBBB");
  const tomorrow = new Date("2026-12-18T00:00:01Z");
  assert.equal((await receive(upload("two", {}, OTHER), bucket, { now: tomorrow, deviceLimit: 1 })).persisted, true);
});

test("all devices together are refused past the daily limit; 0 switches it off; an unlistable bucket takes all", async () => {
  const bucket = new FakeBucket();
  await receive(upload("one"), bucket, { now: NOW, dailyLimit: 1 });
  const second = () => upload("two", { "X-Device-Id": "AAAA-BBBB" }, OTHER);
  await assert.rejects(receive(second(), bucket, { now: NOW, dailyLimit: 1 }), (e) => e.status === 429);
  bucket.broken = true;
  assert.equal((await receive(second(), bucket, { now: NOW, dailyLimit: 1 })).persisted, true);
  bucket.broken = false;
  const third = upload("three", { "X-Device-Id": "CCCC-DDDD" }, "11111111-2222-3333-4444-555555555555");
  assert.equal((await receive(third, bucket, { now: NOW, dailyLimit: 0, deviceLimit: 0 })).persisted, true);
});

test("the Worker answers JSON, refusals in the receiver's own words and storage failures without detail", async () => {
  const bucket = new FakeBucket();
  const ok = await worker.fetch(upload("abc"), { LOGS: bucket });
  assert.equal(ok.status, 200);
  assert.equal(ok.headers.get("Cache-Control"), "no-store");
  const refused = await worker.fetch(upload("abc", { "X-Content-SHA256": "0".repeat(64) }), { LOGS: bucket });
  assert.deepEqual([refused.status, await refused.json()], [400, { error: "Checksum mismatch" }]);
  const failing = { head: async () => null, put: async () => { throw new Error("secret detail"); }, list: async () => ({ objects: [] }) };
  const broken = await worker.fetch(upload("abc", {}, OTHER), { LOGS: failing });
  assert.deepEqual([broken.status, await broken.json()], [500, { error: "Storage unavailable" }]);
});
