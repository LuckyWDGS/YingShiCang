"""List, download and de-obfuscate diagnostic logs that devices uploaded, to R2 and to Aliyun OSS.

Builds after 3.7.4 upload to the R2 bucket first (service/r2_logs) and to OSS when R2 cannot be reached; older
builds upload to OSS only. Every command reads both stores, each one whose read-only key is set:
  R2:  r2.account, r2.accessKeyId, r2.secretAccessKey (an R2 token that may only read ysc-logs), r2.bucket
  OSS: the ysc-log-reader RAM user, OSS_ACCESS_KEY_ID / OSS_ACCESS_KEY_SECRET (process environment first, then
       the Windows user environment, so a fresh `setx` works without restarting) or oss.accessKeyId/-Secret
in log-reader.properties (Git-ignored; log-reader.example.properties is the template) in this checkout or the
main one. Keys are never printed. OSS is asked without the shell's proxy (it fails through it), R2 with it.
Downloads go to .codex/session/logs/, which Git ignores.

  python scripts/fetch_logs.py latest [-n 5] [--download]
  python scripts/fetch_logs.py device K7Q2-9MZD [-n 5] [--download]
  python scripts/fetch_logs.py report <report id>
  python scripts/fetch_logs.py routes [--days 14]   which devices could not reach R2 and fell back to Aliyun
  python scripts/fetch_logs.py config <device ID|report id> [-n 10] [--show-address]
  python scripts/fetch_logs.py match <configuration file, or an address with --fetch>

config shows which VOD configuration a device uses (a mark of its sources, never a name) and how its last loads went.
The address is there only when the user agreed to send it, and is shown only when asked for: it comes from an upload,
which anyone can make up, and a configuration runs its plugins, so open it on the test emulator alone. match makes the
same mark from a configuration of your own and lists the devices that use it. Neither command loads an address by
itself: --fetch reads the text at the address you typed, and nothing in it is run.
"""
import argparse
import base64
import datetime
import gzip
import hashlib
import http.client
import importlib.util
import json
import os
import pathlib
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

ENDPOINT = "https://oss-cn-beijing.aliyuncs.com"
BUCKET = "ying-shi-cang"
R2_BUCKET = "ysc-logs"
# Builds after this version try R2 first: their uploads on Aliyun fell back (the device facts say why).
R2_AFTER = (3, 7, 4)
# Uploads of older builds hold no facts about the configuration: match does not read them.
CONFIG_FROM = (3, 8, 1)
ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / ".codex" / "session" / "logs"
DEVICE = re.compile(r"[0-9A-Z]{4}-[0-9A-Z]{4}")
REPORT = re.compile(r"[0-9a-f-]{36}")
LOG = re.compile(r"logs/(?P<device>[^/]+)/(?P<day>\d{4}-\d{2}-\d{2})/(?P<version>[^_/]+)_(?P<batch>[0-9a-f-]{36})\.log")

sys.stdout.reconfigure(encoding="utf-8")
sys.stderr.reconfigure(encoding="utf-8")


def shown(path):
    try:
        return path.relative_to(ROOT)
    except ValueError:
        return path


CONFIG = "log-reader.properties"


def checkouts():
    """This checkout, then the main one: untracked files (the reader key, Release/) exist only there."""
    roots = [ROOT]
    try:
        common = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "--path-format=absolute", "--git-common-dir"],
                                capture_output=True, text=True, check=True).stdout.strip()
        roots.append(pathlib.Path(common).parent)
    except (OSError, subprocess.CalledProcessError):
        pass
    return list(dict.fromkeys(roots))


def config_files():
    """log-reader.properties in this checkout, then in the main checkout (worktrees share one file)."""
    return [root / CONFIG for root in checkouts()]


def mapping_file(version, flavor):
    """Release/<version>/mapping/<flavor>-mapping.txt; releases that publish only the TV package keep mapping.txt."""
    names = [f"{flavor}-mapping.txt"] + (["mapping.txt"] if flavor == "tv" else [])
    files = [root / "Release" / version / "mapping" / name for root in checkouts() for name in names]
    return next((path for path in files if path.is_file()), files[0])


def read_config():
    """key=value lines; # comments and blank lines are skipped, empty values count as missing."""
    for path in config_files():
        if path.is_file():
            values = {}
            for line in path.read_text(encoding="utf-8-sig").splitlines():
                line = line.strip()
                if line and not line.startswith("#") and "=" in line:
                    key, value = line.split("=", 1)
                    if value.strip():
                        values[key.strip()] = value.strip()
            return path, values
    return None, {}


def credential(name):
    value = os.environ.get(name)
    if value or os.name != "nt":
        return value
    import winreg
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, "Environment") as key:
            return winreg.QueryValueEx(key, name)[0]
    except OSError:
        return None


def version_of(text):
    """(3, 7, 5) for "3.7.5"; (0,) for anything that is not a dotted number."""
    parts = re.findall(r"\d+", text.split("-")[0])
    return tuple(int(part) for part in parts) if parts else (0,)


class OssStore:
    name, label = "aliyun", "阿里云"

    def __init__(self, oss2, bucket):
        self.oss2, self.bucket = oss2, bucket

    def uploads(self, prefix="logs/"):
        found = []
        for item in self.oss2.ObjectIteratorV2(self.bucket, prefix=prefix):
            match = LOG.fullmatch(item.key)
            if match:
                found.append(dict(match.groupdict(), key=item.key, size=item.size, modified=item.last_modified, store=self))
        return found

    def read(self, key):
        try:
            return self.bucket.get_object(key).read()
        except self.oss2.exceptions.NoSuchKey:
            return None


def load_r2_sync():
    """service/update_mirror/r2_sync.py, for its request signing (standard library only, no side effects)."""
    spec = importlib.util.spec_from_file_location("r2_sync", ROOT / "service" / "update_mirror" / "r2_sync.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class R2Store:
    name, label = "r2", "R2"

    def __init__(self, account, bucket, key_id, secret):
        self.host = account + ".r2.cloudflarestorage.com"
        self.name_ = bucket
        self.key_id, self.secret = key_id, secret
        self.sign = load_r2_sync().sign

    def call(self, key="", query=None):
        query = query or {}
        path = "/" + self.name_ + ("/" + key if key else "")
        empty = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        sent = self.sign("GET", self.host, path, query, {}, empty, self.key_id, self.secret,
                         datetime.datetime.now(datetime.timezone.utc))
        del sent["host"]
        url = "https://" + self.host + urllib.parse.quote(path, safe="/-_.~")
        if query:
            url += "?" + urllib.parse.urlencode(sorted(query.items()), quote_via=urllib.parse.quote, safe="-_.~")
        sent["User-Agent"] = "YingShiCang-LogReader/1"
        return urllib.request.urlopen(urllib.request.Request(url, headers=sent), timeout=60)

    def uploads(self, prefix="logs/"):
        found, token = [], None
        while True:
            query = {"list-type": "2", "prefix": prefix}
            if token:
                query["continuation-token"] = token
            with self.call(query=query) as response:
                items, token = parse_listing(response.read())
            for key, size, modified in items:
                match = LOG.fullmatch(key)
                if match:
                    found.append(dict(match.groupdict(), key=key, size=size, modified=modified, store=self))
            if not token:
                return found

    def read(self, key):
        try:
            with self.call(key) as response:
                return response.read()
        except urllib.error.HTTPError as error:
            if error.code == 404:
                return None
            raise


def parse_listing(xml):
    """([(key, size, modified seconds)], continuation token or None) of one ListObjectsV2 answer."""
    root = ET.fromstring(xml)
    for element in root.iter():
        element.tag = element.tag.rsplit("}", 1)[-1]
    items = []
    for item in root.findall("Contents"):
        when = datetime.datetime.fromisoformat((item.findtext("LastModified") or "1970-01-01T00:00:00Z").replace("Z", "+00:00"))
        items.append((item.findtext("Key"), int(item.findtext("Size") or 0), when.timestamp()))
    more = (root.findtext("IsTruncated") or "").lower() == "true"
    return items, root.findtext("NextContinuationToken") if more else None


def open_stores():
    """The stores whose read-only key is set: R2 first, then OSS. Exits when there is neither."""
    path, config = read_config()
    stores, missing = [], []
    r2 = [config.get(name) for name in ("r2.account", "r2.accessKeyId", "r2.secretAccessKey")]
    if all(r2):
        stores.append(R2Store(r2[0], config.get("r2.bucket", R2_BUCKET), r2[1], r2[2]))
    else:
        missing.append("R2（r2.account / r2.accessKeyId / r2.secretAccessKey）")
    key_id, secret = credential("OSS_ACCESS_KEY_ID"), credential("OSS_ACCESS_KEY_SECRET")
    if not key_id or not secret:
        key_id, secret = config.get("oss.accessKeyId"), config.get("oss.accessKeySecret")
    if key_id and secret:
        try:
            import oss2
        except ImportError:
            sys.exit("缺少阿里云 OSS SDK：python -m pip install oss2")
        session = oss2.Session()
        # The shell's proxy breaks OSS requests from here (2026-11); R2 still goes through it.
        if hasattr(session, "session"):
            session.session.trust_env = False
        endpoint, bucket = config.get("oss.endpoint", ENDPOINT), config.get("oss.bucket", BUCKET)
        stores.append(OssStore(oss2, oss2.Bucket(oss2.Auth(key_id, secret), endpoint, bucket, session=session)))
    else:
        missing.append("阿里云（oss.accessKeyId / oss.accessKeySecret）")
    where = f"（已找到 {shown(path)}）" if path else f"（主目录还没有 {CONFIG}，可复制 log-reader.example.properties）"
    if not stores:
        sys.exit(f"缺少只读凭证：在 {CONFIG} 填入 {'、'.join(missing)}{where}；"
                 "见 docs/日志上传-R2部署.md 和 docs/日志上传-阿里云OSS部署.md")
    for item in missing:
        print(f"未读 {item}：{CONFIG} 里没有它的只读 key{where}")
    return stores


def uploads(stores, prefix="logs/"):
    found = []
    for store in stores:
        found += store.uploads(prefix)
    return sorted(found, key=lambda upload: upload["modified"], reverse=True)


def read_json(store, key):
    data = store.read(key)
    return None if data is None else json.loads(data.decode("utf-8"))


def describe(info):
    device = (info or {}).get("device") or {}
    model = " ".join(str(part) for part in (device.get("brand"), device.get("model")) if part) or "?"
    return printable(model), printable(device.get("android", "?")), printable(device.get("app", ""))


def show(rows):
    if not rows:
        print("没有找到日志。")
        return
    for row in rows:
        row["info"] = read_json(row["store"], row["key"][:-4] + ".device.json")
        model, android, app = describe(row["info"])
        when = datetime.datetime.fromtimestamp(row["modified"]).strftime("%Y-%m-%d %H:%M:%S")
        route = ((row["info"] or {}).get("device") or {}).get("upload") or {}
        fell = f"  （R2 失败：{printable(route.get('why', '?'))}）" if route.get("from") == "r2" else ""
        fell += "  有配置地址" if route.get("address") == "attached" else ""
        print(f"{when}  {row['store'].label:<3}  {row['device']:<9}  {model}  Android {android}  App {app or printable(row['version'])}"
              f"  {row['size'] / 1024:.0f} KB  报告 {row['batch']}{fell}")


ADDRESS = re.compile(r"config_address[ \t]+url=")
# In one word of a line: a path, a login, a name with a dot before letters (3.8.2 is none), a four-part number, a port.
ADDRESS_LIKE = re.compile(r"[/\\@]|\w[.\u3002\uff0e\uff61]\w*[^\W\d_]|\d+\.\d+\.\d+\.\d+|:\d|::")


def unpacked(data):
    """3.6.6 and later upload the log gzip-compressed; the stored object and the listed size are the compressed bytes."""
    return gzip.decompress(data) if data[:2] == b"\x1f\x8b" else data


def plain(value):
    """Of what an upload says, the characters that can be shown: a terminal obeys what it is sent."""
    return "".join(c for c in str(value) if c.isprintable())


def printable(value):
    """The same without an address: the facts have none, but anyone can write them (config and match print this)."""
    return " ".join("[hidden]" if ADDRESS_LIKE.search(word) else word for word in plain(value).split(" "))


def address_in(text):
    """The configuration's address: the app writes it at the end of the log it sends; None without one."""
    parts = ADDRESS.split(text)
    return plain(parts[-1].split("\n", 1)[0]) if len(parts) > 1 else None


def without_address(data):
    """
    The log as it is kept here: its address only on request (config --show-address), not in every search of the files.
    Wherever it stands: a log can have broken off inside the line before.
    """
    text = data.decode("utf-8", errors="surrogateescape")
    return re.sub(ADDRESS.pattern + r"[^\n]*", "config_address\turl=[hidden]", text).encode("utf-8", errors="surrogateescape")


def configuration(text):
    """
    The configuration in `text` as an object. Real ones are not strict JSON: comments and trailing commas are taken as
    the app takes them, and so is the Base64 kind. An encrypted one has to be saved decrypted first.
    """
    text = text.lstrip("\ufeff").strip()
    packed = re.search(r"[A-Za-z0-9]{8}\*\*", text)
    if packed and not text.startswith("{"):
        text = base64.b64decode(re.sub(r"\s+", "", text[packed.end():]) + "==").decode("utf-8")
    if text.startswith("2423"):
        raise ValueError("这份配置是加密的，请先存成解密后的 JSON")
    # A string is taken whole, so that "https://" in it is no comment.
    text = re.sub(r'"(?:\\.|[^"\\])*"|//[^\n]*|/\*.*?\*/|^[ \t]*#[^\n]*', lambda token: token[0] if token[0].startswith('"') else " ", text, flags=re.DOTALL | re.MULTILINE)
    text = re.sub(r'"(?:\\.|[^"\\])*"|,(?=\s*[\]}])', lambda token: token[0] if token[0].startswith('"') else "", text)
    try:
        found = json.loads(text, strict=False)
    except json.JSONDecodeError as error:
        raise ValueError(f"不是能读的 JSON：第 {error.lineno} 行") from None
    if not isinstance(found, dict) or not isinstance(found.get("sites"), list):
        raise ValueError("里面没有片源（sites）：如果这是仓库或线路目录，请换成其中一条线路的配置")
    return found


# What Java's trim() takes off; str.strip() takes more, a full-width space among them.
TRIMMED = "".join(map(chr, range(0x21)))


def mark(config):
    """The mark of a configuration's sources, as the app makes it (ConfigFacts): both tests hold the same example."""
    def text(value):
        if isinstance(value, bool):
            return str(value).lower()
        return "" if value is None or isinstance(value, (dict, list)) else str(value)

    lines = {}
    for site in config["sites"]:
        key = text(site.get("key")) if isinstance(site, dict) else ""
        if key and key not in lines:
            path = re.sub(r"/+$", "", re.sub(r"[?#].*$", "", text(site.get("api")).strip(TRIMMED), flags=re.DOTALL))
            lines[key] = key + "\t" + path[path.rfind("/") + 1:]
    # Java orders strings by their UTF-16 units.
    ordered = sorted(lines.values(), key=lambda line: line.encode("utf-16-be", "surrogatepass"))
    return hashlib.sha256("\n".join(ordered).encode("utf-8", "replace")).hexdigest()[:16]


def report_facts(row, info, show_address=False):
    """What one upload says about the configuration, as lines to print."""
    device = (info or {}).get("device") or {}
    config, route = device.get("config"), device.get("upload") or {}
    when = datetime.datetime.fromtimestamp(row["modified"]).strftime("%Y-%m-%d %H:%M:%S")
    by = route.get("by", "manual")
    lines = [f"{when}  App {printable(row['version'])}  {'手动' if by == 'manual' else '自动（' + printable(by).removeprefix('auto:') + '）'}  报告 {row['batch']}"]
    if not isinstance(config, dict):
        return lines + ["  这一版的日志还没有配置情况"] + address_facts(row, route, show_address)
    for name, title in (("cfg", "正在用的配置"), ("sites", "片源"), ("plugin", "插件包"), ("catalog", "来自目录"), ("paused", "加载已暂停"),
                        ("load", "这次启动的加载"), ("before", "上次启动的加载"), ("error", "没有取到")):
        if config.get(name):
            lines.append(f"  {title}：{printable(config[name])}")
    if not config.get("cfg") and not config.get("error"):
        lines.append("  上传时没有载入任何配置")
    return lines + address_facts(row, route, show_address)


def address_facts(row, route, show_address):
    """What became of the configuration's address with that upload."""
    lines, address = [], str(route.get("address", ""))
    if address == "attached":
        if show_address:
            lines.append("  配置地址：" + (address_in(unpacked(row["store"].read(row["key"])).decode("utf-8", errors="replace")) or "日志里没有找到"))
            lines.append("  （地址来自上传，谁都可以伪造；打开配置就会运行里面的插件，只在测试模拟器里打开）")
        else:
            lines.append("  配置地址：有，加 --show-address 才显示")
    elif address.startswith("kept:"):
        lines.append(f"  配置地址：没有附，地址不适合外传（{printable(address).removeprefix('kept:')}）")
    return lines


def users_of(rows, wanted, read):
    """
    Per device that had the configuration `wanted` in an upload: the newest such upload, its facts, and what its newest
    upload of all says of it (STATES). rows are newest first; read(row) gives an upload's device facts.
    """
    def told(config, *names):
        return f"cfg={wanted}" in " ".join(str(config.get(name)) for name in names)

    def state(config):
        if config.get("cfg"):
            return "held" if config["cfg"] == wanted else "other"
        # Nothing is held: the last load, of this start, or of the one before when this one has not tried any.
        last = "load" if config.get("load") else "before"
        return "tried" if told(config, last) and not str(config[last]).startswith("ok") else "other"

    newest, found = {}, {}
    for row in rows:
        # A build before CONFIG_FROM, gone back to, says nothing either: its facts are not worth a request.
        config = ((read(row) or {}).get("device") or {}).get("config") if version_of(row["version"]) >= CONFIG_FROM else None
        if not isinstance(config, dict):
            # What an earlier upload said is not what is in use now.
            newest.setdefault(row["device"], "untold")
            continue
        newest.setdefault(row["device"], state(config))
        if (config.get("cfg") == wanted or told(config, "load", "before")) and row["device"] not in found:
            found[row["device"]] = {"row": row, "config": config, "now": newest[row["device"]]}
    return found


STATES = {"untold": "最近一次上传没有写配置", "held": "最近一次上传还在用", "tried": "最近一次加载的是它，没有载入成功", "other": "最近一次上传没有在用"}


def print_users(found, wanted):
    print(f"配置标记 {wanted}：{len(found)} 台设备用过")
    for device, entry in found.items():
        when = datetime.datetime.fromtimestamp(entry["row"]["modified"]).strftime("%Y-%m-%d %H:%M")
        print(f"  {printable(device)}  {when}  App {printable(entry['row']['version'])}  {STATES[entry['now']]}"
              f"  加载 {printable(entry['config'].get('load', '?'))}  报告 {entry['row']['batch']}")
    if found:
        print("标记只看各片源的 key 和 api 的末段：标记相同，可能是同一份。")


def configuration_text(source, fetch):
    """The text of a configuration of the reader's own: a file, or the address typed, which is read only with --fetch."""
    if not re.match(r"(?i)https?://", source):
        path = pathlib.Path(source)
        if not path.is_file():
            sys.exit("没有这个文件。要比的是地址的话，请写全 http:// 或 https://，并加 --fetch。")
        return path.read_text(encoding="utf-8-sig", errors="replace")
    if not fetch:
        sys.exit("这是一个地址。加 --fetch 才会去下载这份配置的文字（不会运行里面的东西）；也可以先自己存成文件再比。")
    try:
        with urllib.request.urlopen(urllib.request.Request(source, headers={"User-Agent": "okhttp/4.12.0"}), timeout=30) as response:
            return response.read(8 * 1024 * 1024).decode("utf-8", errors="replace")
    except (OSError, ValueError, http.client.HTTPException) as error:
        # Its words can hold the address (InvalidURL's do): the class and the status say what is wrong.
        status = f"（HTTP {error.code}）" if isinstance(error, urllib.error.HTTPError) else ""
        cause = getattr(error, "reason", None)
        sys.exit(f"没有下载到这份配置：{type(cause if isinstance(cause, Exception) else error).__name__}{status}")


def download(row):
    store = row["store"]
    target = OUT / row["device"] / row["day"]
    target.mkdir(parents=True, exist_ok=True)
    log = target / pathlib.PurePosixPath(row["key"]).name
    if not (log.is_file() and log.stat().st_size == row["size"]):
        log.write_bytes(without_address(unpacked(store.read(row["key"]))))
    info = row.get("info") or read_json(store, row["key"][:-4] + ".device.json")
    if info is not None:
        log.with_suffix(".device.json").write_text(json.dumps(info, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"已下载 {shown(log)}")
    retrace(log, row["version"], info)


def routes(rows, profile_of, since):
    """
    Where the uploads of builds that try R2 first went, from day `since` (UTC, "YYYY-MM-DD") on: per device, the
    uploads R2 took and those that fell back to Aliyun, with why. profile_of(row) reads an Aliyun upload's device
    facts. Older builds (Aliyun only) and builds without an R2 address (private builds) are counted apart.
    """
    devices, old, private = {}, set(), set()
    for row in rows:
        if row["day"] < since:
            continue
        if row["store"].name == "r2":
            entry = devices.setdefault(row["device"], {"r2": 0, "fallback": {}, "info": None})
            entry["r2"] += 1
        elif version_of(row["version"]) > R2_AFTER:
            info = profile_of(row) or {}
            route = (info.get("device") or {}).get("upload") or {}
            if route.get("from") != "r2":
                private.add(row["device"])
                continue
            entry = devices.setdefault(row["device"], {"r2": 0, "fallback": {}, "info": None})
            why = printable(route.get("why", "?"))
            entry["fallback"][why] = entry["fallback"].get(why, 0) + 1
            entry["info"] = entry["info"] or info
        else:
            old.add(row["device"])
    return devices, old - set(devices), private - set(devices)


def print_routes(devices, old, private, since):
    fell = {device: entry for device, entry in devices.items() if entry["fallback"]}
    direct = [device for device, entry in devices.items() if entry["r2"] and not entry["fallback"]]
    print(f"{since} 起（UTC），先试 R2 的版本：{len(devices)} 台设备上传过")
    print(f"  只传到 R2：{len(direct)} 台，{sum(devices[d]['r2'] for d in direct)} 次")
    print(f"  R2 失败改传阿里云：{len(fell)} 台，{sum(sum(e['fallback'].values()) for e in fell.values())} 次")
    for device, entry in sorted(fell.items(), key=lambda item: -sum(item[1]["fallback"].values())):
        model, android, app = describe(entry["info"])
        why = ", ".join(f"{kind}×{count}" for kind, count in sorted(entry["fallback"].items(), key=lambda kv: -kv[1]))
        also = f"，也直接传到 R2 {entry['r2']} 次" if entry["r2"] else "，从未传到 R2"
        print(f"    {device}  {model}  Android {android}  App {app}  原因 {why}{also}")
    print(f"  旧版本（只传阿里云，不计入）：{len(old)} 台")
    if private:
        print(f"  没有 R2 地址的构建（不计入）：{len(private)} 台 {' '.join(sorted(private))}")
    if devices:
        print(f"  改传比例：{len(fell)}/{len(devices)} 台设备")


def retrace_tool():
    sdk = pathlib.Path(os.environ.get("ANDROID_HOME") or pathlib.Path.home() / "AppData/Local/Android/Sdk")
    tools = sorted(sdk.glob("cmdline-tools/*/bin/retrace.bat")) + sorted(sdk.glob("cmdline-tools/*/bin/retrace"))
    return tools[-1] if tools else None


def expand(line):
    """A one-line crash summary (uncaught) or ANR main-thread summary (anr_trace) as a stack trace retrace can read."""
    stamp, event, summary = line.split("\t", 2)
    if event == "anr_trace":
        trace = summary.replace(" | waits=", "\nwaits=").replace(" holder=", "\nholder=").replace(" | mpv ", "\nmpv ").replace(" at ", "\n\tat ")
        return f"# {stamp} ANR\n{trace}\n"
    trace = summary.replace(" | caused by ", "\nCaused by: ").replace(" at ", "\n\tat ")
    return f"# {stamp}\n{trace}\n"


def traced(line):
    """Java crashes, and ANRs whose main thread was read (from 3.7.6)."""
    parts = line.split("\t", 2)
    if len(parts) < 3:
        return False
    return parts[1] == "uncaught" or (parts[1] == "anr_trace" and " at " in parts[2])


def retrace(log, version, info):
    """Expand each one-line crash or ANR summary into a stack trace and run R8 retrace over it."""
    crashes = [line for line in log.read_text(encoding="utf-8", errors="replace").splitlines() if traced(line)]
    if not crashes:
        return
    flavor = "phone" if "mobile" in describe(info)[2] else "tv"
    mapping = mapping_file(version, flavor)
    tool = retrace_tool()
    if not mapping.is_file() or tool is None:
        reason = f"没有 {shown(mapping)}" if tool else "未找到 Android SDK 的 retrace"
        print(f"  {len(crashes)} 条崩溃或 ANR 未还原：{reason}")
        return
    expanded = [expand(line) for line in crashes]
    raw = log.with_suffix(".crash.txt")
    raw.write_text("\n".join(expanded), encoding="utf-8")
    result = subprocess.run([str(tool), str(mapping), str(raw)], capture_output=True, text=True,
                            encoding="utf-8", errors="replace", shell=tool.suffix == ".bat")
    if result.returncode:
        print(f"  retrace 失败：{(result.stderr or result.stdout).strip()[:200]}")
        return
    out = log.with_suffix(".retraced.log")
    out.write_text(result.stdout, encoding="utf-8")
    print(f"  {len(crashes)} 条崩溃或 ANR 已还原 -> {shown(out)}")


def main():
    parser = argparse.ArgumentParser(description="列出、下载并还原设备上传到 R2 和阿里云 OSS 的诊断日志（只读）")
    sub = parser.add_subparsers(dest="command", required=True)
    latest = sub.add_parser("latest", help="所有设备中最新的上传")
    device = sub.add_parser("device", help="某台设备的最近上传")
    device.add_argument("device_id", help="设备 ID，例如 K7Q2-9MZD")
    report = sub.add_parser("report", help="按报告编号查找并下载")
    report.add_argument("report_id")
    route = sub.add_parser("routes", help="哪些设备连不上 R2、改传了阿里云")
    route.add_argument("--days", type=int, default=14, help="看最近几天（默认 14）")
    config = sub.add_parser("config", help="设备或某次上传用的配置和加载情况")
    config.add_argument("which", help="设备 ID 或报告编号")
    config.add_argument("-n", type=int, default=10, help="看这台设备最近几次上传（默认 10）")
    config.add_argument("--show-address", action="store_true", help="显示随日志附上的配置地址")
    match = sub.add_parser("match", help="哪些设备用的是你手上的这份配置")
    match.add_argument("source", help="配置文件；或一个地址，要加 --fetch")
    match.add_argument("--fetch", action="store_true", help="下载你输入的这个地址的文字来比对")
    for command in (latest, device):
        command.add_argument("-n", type=int, default=5, help="显示条数（默认 5）")
        command.add_argument("--download", action="store_true", help="下载到 .codex/session/logs/")
    args = parser.parse_args()

    if args.command == "device" and not DEVICE.fullmatch(args.device_id.upper()):
        parser.error("设备 ID 格式应为 XXXX-XXXX（数字和大写字母）")
    if args.command == "report" and not REPORT.fullmatch(args.report_id.lower()):
        parser.error("报告编号应为 36 位 UUID")
    if args.command == "config" and not DEVICE.fullmatch(args.which.upper()) and not REPORT.fullmatch(args.which.lower()):
        parser.error("请给出设备 ID（XXXX-XXXX）或 36 位的报告编号")
    if args.command == "match":
        try:
            wanted = mark(configuration(configuration_text(args.source, args.fetch)))
        except (ValueError, OSError) as error:
            sys.exit(f"读不出这份配置：{error}")
    stores = open_stores()
    try:
        if args.command == "match":
            print_users(users_of(uploads(stores), wanted, lambda row: read_json(row["store"], row["key"][:-4] + ".device.json")), wanted)
            return
        if args.command == "config":
            if DEVICE.fullmatch(args.which.upper()):
                rows = uploads(stores, f"logs/{args.which.upper()}/")[:args.n]
            else:
                rows = [row for row in uploads(stores) if row["batch"] == args.which.lower()]
            if not rows:
                print("没有找到日志。")
            for row in rows:
                print("\n".join(report_facts(row, read_json(row["store"], row["key"][:-4] + ".device.json"), args.show_address)))
            return
        if args.command == "routes":
            since = (datetime.datetime.now(datetime.timezone.utc).date() - datetime.timedelta(days=args.days)).isoformat()
            found = uploads(stores)
            print_routes(*routes(found, lambda row: read_json(row["store"], row["key"][:-4] + ".device.json"), since), since)
            if not any(store.name == "r2" for store in stores) or not any(store.name == "aliyun" for store in stores):
                print("注意：只读了一个存储，结果不完整。")
            return
        if args.command == "latest":
            rows = uploads(stores)[:args.n]
        elif args.command == "device":
            device_id = args.device_id.upper()
            profiles = [profile for profile in (read_json(store, f"logs/{device_id}/device.json") for store in stores) if profile]
            if profiles:
                profile = max(profiles, key=lambda item: item.get("uploadedAt", ""))
                model, android, app = describe(profile)
                print(f"设备 {device_id}：{model}，Android {android}，App {app}，最近上传 {plain(profile.get('uploadedAt', '?'))}")
            rows = uploads(stores, f"logs/{device_id}/")[:args.n]
        else:
            rows = [row for row in uploads(stores) if row["batch"] == args.report_id.lower()]
        show(rows)
        if args.command == "report" or args.download:
            for row in rows:
                download(row)
    except urllib.error.HTTPError as error:
        sys.exit(f"R2 请求失败（HTTP {error.code}）：请确认只读令牌可以读 {R2_BUCKET}")
    except Exception as error:
        status = getattr(error, "status", None)
        if status is None or type(error).__module__.split(".")[0] != "oss2":
            raise
        if status == 403:
            sys.exit(f"阿里云没有权限（403）：{getattr(error, 'message', '')}。请确认只读用户已授权 ysc-log-oss-read。")
        sys.exit(f"OSS 请求失败（HTTP {status}）：{getattr(error, 'message', '')}")


if __name__ == "__main__":
    main()
