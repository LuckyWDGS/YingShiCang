#!/usr/bin/env python3
"""Copy the latest YingShiCang GitHub Release to the update mirror (a Cloudflare R2 bucket on the publisher's domain).

Run it after publishing a release on GitHub:

  python service/update_mirror/r2_sync.py            copy the latest release, then check it through the public address
  python service/update_mirror/r2_sync.py --check    read-only: the keys, the bucket, and what the public address
                                                     hands out

GitHub stays the source of truth: latest.json holds the GitHub API answer byte for byte, every copied file must
match the size and SHA-256 digest GitHub declares for it, and latest.json is written last, once every file has
been fetched through the public address the way the app fetches it, so the app never sees a release whose files
it cannot get yet. Files already in Release/<version>/ are used when they match; the rest is downloaded from
GitHub. Standard library only.

Configuration: r2-mirror.properties (ignored by Git; r2-mirror.example.properties is the template) in this
checkout or the main one. The keys are never printed.
"""

import argparse
import datetime
import hashlib
import hmac
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[2]
CONFIG = "r2-mirror.properties"
API = "https://api.github.com/repos/LuckyWDGS/YingShiCang/releases/latest"
WEB_ROOT = "https://github.com/LuckyWDGS/YingShiCang/releases/download/"
KEEP = 2
MAX_RELEASE = 1_048_576
MAX_ASSET = 300_000_000
MAX_TOTAL = 1_000_000_000
TAG = re.compile(r"v?[0-9]+\.[0-9]+\.[0-9]+")
NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,199}")
DIGEST = re.compile(r"sha256:([a-f0-9]{64})")
# Visible ASCII without spaces: what may follow "Bearer " in a header.
TOKEN = re.compile(r"[!-~]{8,512}")
USER_AGENT = "YingShiCang-Mirror/1"
EMPTY_SHA = hashlib.sha256(b"").hexdigest()
# The files of a tag never change, but a day is enough for the edge: a longer life would keep serving old bytes
# if a file ever had to be replaced. latest.json is asked from the bucket every time.
CACHE_FILES = "public, max-age=86400"
CACHE_LATEST = "no-cache"
# Cloudflare keeps a 404 for three minutes: how often to look whether it has gone, and when to stop waiting.
MISSING_PAUSE = 15
MISSING_PATIENCE = 300


class MirrorError(Exception):
    pass


def log(message):
    print(message, flush=True)


def retrying(call, what, tries=4, pause=2):
    """The answer of call(), asked again after a network failure or a 5xx/429 answer.

    The publisher's own line drops connections now and then (2026-11-30: three requests to api.github.com in a
    row cut off inside the TLS handshake, then one that worked). Other HTTP answers are final.
    """
    for attempt in range(1, tries + 1):
        try:
            return call()
        except urllib.error.HTTPError as error:
            if attempt == tries or error.code < 500 and error.code != 429:
                raise
            failure = f"HTTP {error.code}"
        except (urllib.error.URLError, OSError) as error:
            if attempt == tries:
                raise
            failure = type(error).__name__
        log(f"  {what}失败（{failure}），{pause * attempt} 秒后第 {attempt} 次重试")
        time.sleep(pause * attempt)


# ---- configuration

def checkouts():
    """This checkout, then the main one: untracked files (the keys, Release/) may exist only there."""
    roots = [ROOT]
    try:
        common = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "--path-format=absolute", "--git-common-dir"],
                                capture_output=True, text=True, check=True).stdout.strip()
        roots.append(pathlib.Path(common).parent)
    except (OSError, subprocess.CalledProcessError):
        pass
    return list(dict.fromkeys(roots))


def parse_properties(text):
    """key=value lines; # comments and blank lines are skipped."""
    values = {}
    for line in text.splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip()
    return values


def validate_config(values):
    """The five settings, or a MirrorError naming what is missing or malformed (never a key's value)."""
    names = {"r2.accountId": r"[0-9a-f]{32}", "r2.bucket": r"[a-z0-9][a-z0-9-]{1,61}[a-z0-9]",
             "r2.publicUrl": r"https://[A-Za-z0-9.-]+(:[0-9]+)?(/[A-Za-z0-9._~/-]*)?",
             "r2.accessKeyId": r"\S+", "r2.secretAccessKey": r"\S+"}
    missing = [name for name in names if not values.get(name)]
    if missing:
        raise MirrorError("配置缺少：" + "、".join(missing))
    wrong = [name for name, pattern in names.items() if not re.fullmatch(pattern, values[name])]
    if wrong:
        raise MirrorError("配置格式不对：" + "、".join(wrong))
    return {"account": values["r2.accountId"], "bucket": values["r2.bucket"],
            "public": values["r2.publicUrl"].rstrip("/") + "/",
            "key_id": values["r2.accessKeyId"], "secret": values["r2.secretAccessKey"]}


def read_config():
    for root in checkouts():
        path = root / CONFIG
        if path.is_file():
            return validate_config(parse_properties(path.read_text(encoding="utf-8-sig")))
    raise MirrorError(f"没有找到 {CONFIG}（复制 r2-mirror.example.properties 后填写）")


# ---- the bucket (S3 API, AWS Signature Version 4)

def sign(method, host, path, query, headers, payload_sha, key_id, secret, when, region="auto", service="s3"):
    """The headers to send for one signed request: the given ones plus the date, the payload hash and Authorization."""
    stamp = when.strftime("%Y%m%dT%H%M%SZ")
    day = stamp[:8]
    signed = {name.lower(): " ".join(str(value).split()) for name, value in headers.items()}
    signed.update({"host": host, "x-amz-content-sha256": payload_sha, "x-amz-date": stamp})
    names = sorted(signed)
    canonical_query = "&".join(f"{urllib.parse.quote(k, safe='-_.~')}={urllib.parse.quote(str(v), safe='-_.~')}"
                               for k, v in sorted(query.items()))
    canonical = "\n".join([method, urllib.parse.quote(path, safe="/-_.~"), canonical_query,
                           "".join(f"{name}:{signed[name]}\n" for name in names), ";".join(names), payload_sha])
    scope = f"{day}/{region}/{service}/aws4_request"
    to_sign = "\n".join(["AWS4-HMAC-SHA256", stamp, scope, hashlib.sha256(canonical.encode()).hexdigest()])
    key = ("AWS4" + secret).encode()
    for part in (day, region, service, "aws4_request"):
        key = hmac.new(key, part.encode(), hashlib.sha256).digest()
    signature = hmac.new(key, to_sign.encode(), hashlib.sha256).hexdigest()
    signed["authorization"] = (f"AWS4-HMAC-SHA256 Credential={key_id}/{scope},"
                               f"SignedHeaders={';'.join(names)},Signature={signature}")
    return signed


class Bucket:
    def __init__(self, config):
        self.host = config["account"] + ".r2.cloudflarestorage.com"
        self.name = config["bucket"]
        self.key_id = config["key_id"]
        self.secret = config["secret"]

    def call(self, method, key="", query=None, headers=None, body=None, payload_sha=EMPTY_SHA, timeout=120):
        """The open response; an HTTP error answer is raised as urllib.error.HTTPError."""
        query = query or {}
        path = "/" + self.name + ("/" + key if key else "")
        sent = sign(method, self.host, path, query, headers or {}, payload_sha, self.key_id, self.secret,
                    datetime.datetime.now(datetime.timezone.utc))
        del sent["host"]  # urllib writes the same Host itself
        url = "https://" + self.host + urllib.parse.quote(path, safe="/-_.~")
        if query:
            url += "?" + urllib.parse.urlencode(sorted(query.items()), quote_via=urllib.parse.quote, safe="-_.~")
        sent["User-Agent"] = USER_AGENT
        return urllib.request.urlopen(urllib.request.Request(url, data=body, method=method, headers=sent), timeout=timeout)

    def head(self, key):
        """(size, sha256 recorded at upload or None), or None when the object is not there."""
        def ask():
            try:
                with self.call("HEAD", key) as response:
                    return int(response.headers.get("Content-Length", "-1")), response.headers.get("x-amz-meta-sha256")
            except urllib.error.HTTPError as error:
                if error.code == 404:
                    return None
                raise
        return retrying(ask, "读取镜像文件信息")

    def put(self, key, source, size, sha, content_type, cache):
        """source: the bytes, or the path of the file (opened again for every attempt)."""
        headers = {"Content-Type": content_type, "Cache-Control": cache, "x-amz-meta-sha256": sha,
                   "Content-Length": str(size)}

        def send():
            body = source if isinstance(source, bytes) else open(source, "rb")
            try:
                with self.call("PUT", key, headers=headers, body=body, payload_sha=sha, timeout=300):
                    pass
            finally:
                if not isinstance(source, bytes):
                    body.close()
        retrying(send, "上传")

    def delete(self, key):
        def remove():
            with self.call("DELETE", key):
                pass
        retrying(remove, "清理")

    def keys(self, prefix=""):
        found, token = [], None
        while True:
            query = {"list-type": "2", "prefix": prefix}
            if token:
                query["continuation-token"] = token
            def page_of(query=query):
                with self.call("GET", query=query) as response:
                    return parse_listing(response.read())
            page, token = retrying(page_of, "列出镜像文件")
            found += page
            if not token:
                return found


def parse_listing(xml):
    """(keys, continuation token or None) of one ListObjectsV2 answer."""
    root = ET.fromstring(xml)
    for element in root.iter():
        element.tag = element.tag.rsplit("}", 1)[-1]
    keys = [item.findtext("Key") for item in root.findall("Contents")]
    more = (root.findtext("IsTruncated") or "").lower() == "true"
    return keys, root.findtext("NextContinuationToken") if more else None


def explain(error):
    """An S3 error answer in a few words: the status and the service's own code, never the request."""
    try:
        code = ET.fromstring(error.read()).findtext("Code")
    except Exception:
        code = None
    hints = {"InvalidAccessKeyId": "访问密钥 ID 不对", "SignatureDoesNotMatch": "机密访问密钥不对",
             "AccessDenied": "令牌没有这个桶的读写权限", "NoSuchBucket": "桶名不对，或桶不在这个账户里"}
    return f"HTTP {error.code} {code or ''}".strip() + (f"（{hints[code]}）" if code in hints else "")


# ---- GitHub

def request(url, headers=None, timeout=60):
    merged = {"User-Agent": USER_AGENT}
    merged.update(headers or {})
    return urllib.request.urlopen(urllib.request.Request(url, headers=merged), timeout=timeout)


def github_token(environ=None, run=subprocess.run):
    """A GitHub token this machine has, or None: GH_TOKEN, GITHUB_TOKEN, else the one the GitHub CLI is signed in with.

    Requests without one share an hourly allowance with everything else that leaves through the same address,
    and the publisher's machine had none left (2026-12-05: --check ended in HTTP 403 twice while gh, signed in,
    was answered). The token is sent to api.github.com only and is never printed.
    """
    environ = os.environ if environ is None else environ
    for name in ("GH_TOKEN", "GITHUB_TOKEN"):
        value = environ.get(name, "").strip()
        if TOKEN.fullmatch(value):
            return value
    try:
        done = run(["gh", "auth", "token", "--hostname", "github.com"], capture_output=True, text=True, timeout=15)
    except (OSError, subprocess.SubprocessError):
        return None
    value = done.stdout.strip() if done.returncode == 0 else ""
    return value if TOKEN.fullmatch(value) else None


class ApiOnly(urllib.request.HTTPRedirectHandler):
    """A request that carries the token is not followed anywhere but api.github.com (urllib resends its headers)."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not newurl.startswith("https://api.github.com/"):
            return None
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def ask_github(token=None):
    """The bytes of GitHub's answer for the latest release, asked with the token when there is one."""
    headers = {"User-Agent": USER_AGENT, "Accept": "application/vnd.github+json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    opener = urllib.request.build_opener(ApiOnly)
    with opener.open(urllib.request.Request(API, headers=headers), timeout=60) as response:
        return response.read(MAX_RELEASE + 1)


def fetch_release(token=None):
    token = token or github_token()
    try:
        try:
            raw = retrying(lambda: ask_github(token), "读取 GitHub 版本信息")
        except urllib.error.HTTPError as error:
            if not token or error.code not in (401, 403):
                raise
            # A token that has expired or may not read this repository: the release is public, ask without it.
            log(f"  GitHub 没有接受这台机器的令牌（HTTP {error.code}），改为不带令牌读取")
            token = None
            raw = retrying(ask_github, "读取 GitHub 版本信息")
    except urllib.error.HTTPError as error:
        if error.code in (403, 429) and error.headers.get("x-ratelimit-remaining") == "0":
            raise MirrorError(f"GitHub 的请求额度用完了（HTTP {error.code}，"
                              + ("带令牌" if token else "未带令牌：登录 gh 或设置 GH_TOKEN 后再试") + "）")
        raise
    if len(raw) > MAX_RELEASE:
        raise MirrorError("GitHub 的版本信息过大")
    return raw


def assets_of(release):
    """(tag, [(name, url, size, sha256)]) of the files the app reads: the package list and the packages."""
    if release.get("draft") or release.get("prerelease"):
        raise MirrorError("GitHub 最新版本不是正式发布的版本")
    tag = release.get("tag_name", "")
    if not TAG.fullmatch(tag):
        raise MirrorError("发布标签不是有效的版本号")
    wanted, total = [], 0
    for asset in release.get("assets", []):
        name = asset.get("name", "")
        if name != "release-manifest.json" and not name.endswith(".apk"):
            continue
        if not NAME.fullmatch(name) or ".." in name:
            raise MirrorError("附件名称无效")
        if asset.get("state") != "uploaded":
            raise MirrorError("附件还没有上传完成：" + name)
        url = asset.get("browser_download_url", "")
        if url != WEB_ROOT + tag + "/" + name:
            raise MirrorError("附件地址不属于这个版本：" + name)
        size = asset.get("size")
        if not isinstance(size, int) or size <= 0 or size > MAX_ASSET:
            raise MirrorError("附件大小无效：" + name)
        digest = DIGEST.fullmatch(str(asset.get("digest", "")).lower())
        if not digest:
            raise MirrorError("GitHub 没有给出附件的 SHA-256：" + name)
        total += size
        wanted.append((name, url, size, digest.group(1)))
    if total > MAX_TOTAL:
        raise MirrorError("这个版本太大，不复制")
    if not any(name == "release-manifest.json" for name, *_ in wanted):
        raise MirrorError("这个版本没有 release-manifest.json")
    return tag, wanted


def verified(path, size, sha):
    if not path.is_file() or path.stat().st_size != size:
        return False
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest() == sha


def local_copy(tag, name, size, sha):
    """The file as built here (Release/<version>/), when it is the one GitHub published."""
    for root in checkouts():
        path = root / "Release" / tag.lstrip("v") / name
        if verified(path, size, sha):
            return path
    return None


def download(url, path, size, sha):
    def fetch():
        with request(url, timeout=120) as response, open(path, "wb") as out:
            received = 0
            while True:
                block = response.read(1 << 20)
                if not block:
                    break
                received += len(block)
                if received > size:
                    raise MirrorError("附件比 GitHub 声明的大：" + path.name)
                out.write(block)
    retrying(fetch, "下载")
    if not verified(path, size, sha):
        raise MirrorError("附件大小或 SHA-256 与 GitHub 声明的不符：" + path.name)


# ---- the mirror

def object_key(tag, name):
    return f"download/{tag}/{name}"


def version_of(tag):
    return tuple(int(part) for part in tag.lstrip("v").split("."))


def stale_keys(keys, current, keep=KEEP):
    """The copies to remove: files of every tag but the newest `keep` and the one just published."""
    tags = {}
    for key in keys:
        parts = key.split("/")
        if len(parts) == 3 and parts[0] == "download" and TAG.fullmatch(parts[1]):
            tags.setdefault(parts[1], []).append(key)
    kept = set(sorted(tags, key=version_of, reverse=True)[:keep]) | {current}
    return sorted(key for tag, found in tags.items() if tag not in kept for key in found)


def public_file(url, size, sha):
    """(what is wrong with the file the public address hands out, "" when nothing is; whether time will mend it).

    The whole file by a plain GET, as the app asks for it. A HEAD will not do: it goes through to the bucket, while
    a GET may be answered from Cloudflare's cache, and that keeps a 404 for three minutes whatever has been
    uploaded since. With 3.7.8 (2026-12-22) somebody asked for a package after GitHub had published it and before
    the copy was up; this script asked with HEAD and called the mirror checked, while every GET still got the 404.
    """
    def ask():
        digest, received = hashlib.sha256(), 0
        try:
            with request(url, timeout=60) as response:
                declared = int(response.headers.get("Content-Length", size))
                if declared != size:
                    return f"应为 {size} 字节，实际 {declared}", False
                while received <= size and (block := response.read(1 << 20)):
                    received += len(block)
                    digest.update(block)
        except urllib.error.HTTPError as error:
            if error.code != 404:
                raise
            if error.headers.get("cf-cache-status") in ("HIT", "STALE", "UPDATING"):
                return "HTTP 404，是 Cloudflare 缓存里的回答，最多 3 分钟后过期", True
            return "HTTP 404", False
        if received < size:
            raise ConnectionError("cut off")  # retried: urllib ends such a body as if it were whole
        return ("" if digest.hexdigest() == sha else "SHA-256 不符"), False
    return retrying(ask, "核对公开地址")


def public_fault(config, tag, wanted, patience=0):
    """The first file a device would not get from the public address, and why; "" when it gets every one.

    patience: for how many seconds to wait until a 404 has left Cloudflare's cache.
    """
    for name, _, size, sha in wanted:
        waited = 0
        while True:
            wrong, passing = public_file(config["public"] + object_key(tag, name), size, sha)
            if not wrong:
                break
            if not passing or waited >= patience:
                return f"公开地址上的 {name} 不对（{wrong}）"
            if not waited:
                log(f"  公开地址还取不到  {name}（{wrong}），等它过期")
            time.sleep(MISSING_PAUSE)
            waited += MISSING_PAUSE
        log(f"  公开地址能取到  {name}")
    return ""


def public_latest(config):
    """(bytes, tag) of the latest.json the public address serves now; (None, None) when the mirror is empty."""
    def ask():
        try:
            with request(config["public"] + "latest.json", timeout=30) as response:
                return response.read(MAX_RELEASE + 1)
        except urllib.error.HTTPError as error:
            if error.code == 404:
                return None
            raise
    raw = retrying(ask, "读取公开地址")
    if raw is None:
        return None, None
    try:
        return raw, json.loads(raw).get("tag_name")
    except ValueError:
        raise MirrorError("公开地址上的 latest.json 不是有效的版本信息")


def sync(config):
    bucket = Bucket(config)
    raw = fetch_release()
    tag, wanted = assets_of(json.loads(raw))
    log(f"GitHub 最新版本 {tag}，{len(wanted)} 个文件")
    with tempfile.TemporaryDirectory(prefix="ysc-mirror-") as scratch:
        for name, url, size, sha in wanted:
            key = object_key(tag, name)
            if bucket.head(key) == (size, sha):
                log(f"  已在镜像中  {name}")
                continue
            path = local_copy(tag, name, size, sha)
            if path is None:
                log(f"  从 GitHub 下载  {name}（{size / 1048576:.1f} MB）")
                path = pathlib.Path(scratch) / name
                download(url, path, size, sha)
            log(f"  上传  {name}（{size / 1048576:.1f} MB）")
            kind = "application/json" if name.endswith(".json") else "application/vnd.android.package-archive"
            bucket.put(key, path, size, sha, kind, CACHE_FILES)
            if bucket.head(key) != (size, sha):
                raise MirrorError("上传后核对不上：" + name)
    fault = public_fault(config, tag, wanted, MISSING_PATIENCE)
    if fault:
        raise MirrorError(fault + "；latest.json 未更新")
    # Last: from here on the app is told about this release.
    bucket.put("latest.json", raw, len(raw), hashlib.sha256(raw).hexdigest(), "application/json", CACHE_LATEST)
    served, _ = public_latest(config)
    if served != raw:
        raise MirrorError("公开地址上的 latest.json 与刚上传的不一致")
    for key in stale_keys(bucket.keys("download/"), tag):
        bucket.delete(key)
        log(f"  已清理旧版本  {key}")
    log(f"镜像已更新到 {tag}，公开地址核对通过")


def check(config):
    bucket = Bucket(config)
    keys = bucket.keys()
    tags = sorted({key.split("/")[1] for key in keys if key.startswith("download/") and key.count("/") == 2},
                  key=lambda tag: version_of(tag) if TAG.fullmatch(tag) else (0,))
    log(f"密钥和桶可用：{len(keys)} 个文件" + (f"，版本 {'、'.join(tags)}" if tags else ""))
    _, served = public_latest(config)
    log("公开地址可访问：" + (f"当前提供 {served}" if served else "镜像里还没有 latest.json"))
    tag, wanted = assets_of(json.loads(fetch_release()))
    log(f"GitHub 最新版本 {tag}：" + ("镜像已是最新" if served == tag else "镜像需要同步"))
    if served == tag:
        fault = public_fault(config, tag, wanted)
        if fault:
            raise MirrorError(fault)


def main(argv=None):
    parser = argparse.ArgumentParser(description="把 GitHub 最新正式版本复制到更新镜像（Cloudflare R2）")
    parser.add_argument("--check", action="store_true", help="只检查密钥、桶和公开地址，不写入任何内容")
    args = parser.parse_args(argv)
    try:
        config = read_config()
        (check if args.check else sync)(config)
        return 0
    except MirrorError as error:
        log(f"失败：{error}")
    except urllib.error.HTTPError as error:
        log(f"失败：{explain(error)}")
    except (urllib.error.URLError, OSError) as error:
        log(f"失败：网络错误 {type(error).__name__}: {getattr(error, 'reason', error)}")
    return 1


if __name__ == "__main__":
    sys.exit(main())
