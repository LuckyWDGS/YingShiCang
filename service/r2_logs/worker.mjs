/**
 * Cloudflare Worker that takes the app's diagnostic log uploads into a private R2 bucket (user 2026-12-17).
 *
 * The same protocol as the Aliyun function (service/aliyun_fc/index.py), which stays as the fallback: the app
 * POSTs one gzip-compressed batch with X-Batch-Id (UUID), X-Content-SHA256 (of the bytes sent) and X-App-Version,
 * plus optional X-Device-Id ("XXXX-XXXX") and X-Device-Info (base64url JSON). The Worker checks the digest, stores
 * the batch without overwriting a different one, and answers the receipt the app needs before it clears its log.
 *
 * Layout in the bucket (bound as LOGS; how long objects stay is the bucket's lifecycle rule, 180 days):
 *   logs/<device id>/device.json                         latest device facts
 *   logs/<device id>/<UTC date>/<version>_<batch>.log     the log as sent (gzip)
 *   logs/<device id>/<UTC date>/<version>_<batch>.device.json
 *   logs/_daily/<UTC date>/<batch>                        empty; one per stored batch, counted for the daily limit
 *
 * Daily limits as on Aliyun: DEVICE_DAILY_LIMIT batches a device and DAILY_LIMIT in all per UTC day (429 past
 * either); a batch already stored is still confirmed. A listing that fails takes the upload without a limit.
 *
 * Variables (Settings → Variables): UPLOAD_TOKEN (optional, "Authorization: Bearer <token>"),
 * DEVICE_DAILY_LIMIT (default 20), DAILY_LIMIT (default 200); 0 switches a limit off.
 * The Worker keeps no addresses, titles or network facts of the uploader: only what the app sends.
 */

export const CAP = 10_000_000;
export const DEVICE_CAP = 8192;
export const DEVICE_DAILY_LIMIT = 20;
export const DAILY_LIMIT = 200;
const BATCH = /^[a-f0-9-]{36}$/;
const DIGEST = /^[a-f0-9]{64}$/;
const VERSION = /^[0-9A-Za-z._+-]{1,40}$/;
const DEVICE_ID = /^[0-9A-Z]{4}-[0-9A-Z]{4}$/;

export class Rejected extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

/** Compares two strings in time that does not depend on where they differ. */
function same(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

function device(value) {
  if (!value) return null;
  if (value.length > DEVICE_CAP) throw new Rejected(400, "Device info too large");
  let data;
  try {
    const base64 = value.replace(/-/g, "+").replace(/_/g, "/") + "=".repeat((4 - (value.length % 4)) % 4);
    const bytes = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
    data = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes));
  } catch {
    throw new Rejected(400, "Invalid device info");
  }
  if (data === null || typeof data !== "object" || Array.isArray(data)) throw new Rejected(400, "Invalid device info");
  return data;
}

/** R2 custom metadata: short printable ASCII. */
function ascii(value, limit = 64) {
  return String(value ?? "").replace(/[^ -~]/g, "?").slice(0, limit);
}

async function sha256(data) {
  const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", data));
  return Array.from(hash, (b) => b.toString(16).padStart(2, "0")).join("");
}

/** Objects under `prefix` ending in `suffix`, counted up to `limit`; 0 when the bucket cannot be listed. */
async function count(bucket, prefix, suffix, limit) {
  try {
    let found = 0;
    let cursor;
    do {
      const page = await bucket.list({ prefix, cursor, limit: 1000 });
      for (const object of page.objects) {
        if (object.key.endsWith(suffix) && ++found >= limit) return found;
      }
      cursor = page.truncated ? page.cursor : undefined;
    } while (cursor);
    return found;
  } catch {
    return 0;
  }
}

async function overLimit(bucket, folder, day, deviceLimit, dailyLimit) {
  if (deviceLimit > 0 && (await count(bucket, `${folder}/${day}/`, ".log", deviceLimit)) >= deviceLimit) return true;
  return dailyLimit > 0 && (await count(bucket, `logs/_daily/${day}/`, "", dailyLimit)) >= dailyLimit;
}

/** Checks one upload and stores it through `bucket` (an R2 binding, or anything with head/put/list). */
export async function receive(request, bucket, options = {}) {
  const { token = "", now = new Date(), deviceLimit = DEVICE_DAILY_LIMIT, dailyLimit = DAILY_LIMIT } = options;
  if (request.method !== "POST") throw new Rejected(405, "POST only");
  const headers = request.headers;
  if (token && !same(headers.get("authorization") || "", "Bearer " + token)) throw new Rejected(401, "Unauthorized");
  const batch = headers.get("x-batch-id") || "";
  const digest = headers.get("x-content-sha256") || "";
  const version = headers.get("x-app-version") || "";
  const deviceId = headers.get("x-device-id") || "";
  if (!BATCH.test(batch) || !DIGEST.test(digest) || !VERSION.test(version)) throw new Rejected(400, "Invalid batch metadata");
  if (deviceId && !DEVICE_ID.test(deviceId)) throw new Rejected(400, "Invalid device id");
  const info = device(headers.get("x-device-info") || "");
  const declared = Number(headers.get("content-length") || "0");
  if (declared > CAP) throw new Rejected(400, "Invalid log size");
  const data = new Uint8Array(await request.arrayBuffer());
  if (!(data.length > 0 && data.length <= CAP)) throw new Rejected(400, "Invalid log size");
  if (!same(await sha256(data), digest)) throw new Rejected(400, "Checksum mismatch");

  const day = now.toISOString().slice(0, 10);
  const folder = `logs/${deviceId || "unknown"}`;
  const key = `${folder}/${day}/${version}_${batch}.log`;
  const meta = { sha256: digest, bytes: String(data.length), appVersion: version, deviceId: deviceId || "unknown" };
  if (info !== null) {
    meta.model = ascii(`${info.brand ?? ""} ${info.model ?? ""}`.trim());
    meta.android = ascii(info.android ?? "");
  }
  let stored = false;
  let existing = null;
  if (await overLimit(bucket, folder, day, deviceLimit, dailyLimit)) {
    // A batch stored before the limit was reached is still confirmed: the app clears its log on that answer.
    existing = await bucket.head(key);
    if (existing === null) throw new Rejected(429, "Daily limit reached");
  } else {
    existing = await bucket.head(key);
    if (existing === null) {
      await bucket.put(key, data, { httpMetadata: { contentType: "application/gzip" }, customMetadata: meta });
      stored = true;
    }
  }
  if (!stored) {
    const kept = existing?.customMetadata || {};
    if (kept.sha256 !== digest || kept.bytes !== String(data.length)) throw new Rejected(409, "Batch identity conflict");
  } else {
    try {
      await bucket.put(`logs/_daily/${day}/${batch}`, new Uint8Array(0));
    } catch {
      // The log is stored; a day's count one short is not worth refusing it for.
    }
  }
  if (info !== null) {
    const profile = JSON.stringify({ deviceId: deviceId || "unknown", batchId: batch, appVersion: version,
      uploadedAt: now.toISOString().replace(/\.\d{3}Z$/, "+00:00"), logKey: key, device: info }, null, 1);
    const json = { httpMetadata: { contentType: "application/json; charset=utf-8" } };
    await bucket.put(key.slice(0, -4) + ".device.json", profile, json);
    if (deviceId) await bucket.put(`${folder}/device.json`, profile, json);
  }
  return { batchId: batch, reportId: batch, deviceId: deviceId || "unknown", persisted: true, sha256: digest, bytes: data.length };
}

function limit(value, fallback) {
  const number = Number.parseInt(value ?? "", 10);
  return Number.isFinite(number) && number >= 0 ? number : fallback;
}

function answer(status, value) {
  return new Response(JSON.stringify(value), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

export default {
  async fetch(request, env) {
    try {
      return answer(200, await receive(request, env.LOGS, {
        token: env.UPLOAD_TOKEN || "",
        deviceLimit: limit(env.DEVICE_DAILY_LIMIT, DEVICE_DAILY_LIMIT),
        dailyLimit: limit(env.DAILY_LIMIT, DAILY_LIMIT),
      }));
    } catch (error) {
      if (error instanceof Rejected) return answer(error.status, { error: error.message });
      // Never echo uploaded content or keys; the app keeps its log and tries again later.
      return answer(500, { error: "Storage unavailable" });
    }
  },
};
