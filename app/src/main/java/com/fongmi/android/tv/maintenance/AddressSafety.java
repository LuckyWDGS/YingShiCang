package com.fongmi.android.tv.maintenance;

import java.net.IDN;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a configuration address may be offered for an upload (user 2026-12-26). Such an address can be somebody's
 * paid or private subscription, or point at their home, and no mask is sure to find the secret in it: so it goes along
 * whole or not at all, and whatever is not plainly a public address is a no. What passes is still shown to the user,
 * who decides; this only keeps the question from being asked about an address that should not leave the device.
 */
public final class AddressSafety {

    static final int MAX_LENGTH = 200;
    private static final Pattern ADDRESS = Pattern.compile("(?i)(https?)://([^/?#]*)([^?#]*)(\\?[^#]*)?(#.*)?");
    /** What a file may end in; "m3u8" and "mp4" would read as codes otherwise. */
    private static final Set<String> EXTENSIONS = Set.of("json", "txt", "js", "py", "php", "jar", "xml", "html", "htm", "md", "m3u", "m3u8",
            "asp", "aspx", "jsp", "bmp", "png", "jpg", "jpeg", "gif", "webp", "conf", "cfg", "ini", "zip", "bin", "mp3", "mp4");
    private static final Set<String> WORDS = Set.of("m3u8", "p2p", "mp3", "mp4", "h264", "h265", "utf8", "githubusercontent");
    /** A path that has one of these names whose it is, or is followed by what must not be passed on. */
    private static final Set<String> PRIVATE = Set.of("token", "tokens", "key", "keys", "apikey", "auth", "oauth", "sign", "signature", "sig",
            "user", "users", "uid", "uuid", "account", "accounts", "member", "members", "vip", "subscribe", "subscription", "sub", "password",
            "passwd", "pass", "pwd", "pw", "pin", "code", "secret", "secrets", "private", "personal", "login", "session", "cookie", "ticket", "share");
    /** And these also in the middle of a word: mytoken, usersecret. */
    private static final List<String> PRIVATE_PARTS = List.of("token", "secret", "passw", "apikey", "subscri");
    private static final List<String> PRIVATE_HAN = List.of("口令", "密码", "密钥", "会员", "私人", "私有", "个人", "账号", "帐号", "订阅", "授权", "用户");
    /** Parameters that choose a version or a form; anything else, however short, may be a key (k, code, pin, sig …). */
    private static final Set<String> PARAMETERS = Set.of("v", "ver", "version", "type", "format", "raw", "ref", "ref_type", "inline", "lang", "charset");
    /** The values such a parameter has; eight letters nobody can read are a key under any name (v=kqxzwvbn). */
    private static final Pattern VALUE = Pattern.compile("(?i)true|false|main|master|heads|tags|json|txt|text|raw|html|js|m3u8?|tvbox|zh|cn|en|gbk|v?\\d{1,2}(\\.\\d{1,2}){0,2}");
    /** Names that are only good inside a network. */
    private static final Set<String> LOCAL = Set.of("local", "localhost", "localdomain", "lan", "internal", "intranet", "corp", "home", "arpa",
            "private", "test", "invalid", "example", "onion", "router");
    /** A label that says the machine stands at home, whoever owns the name. */
    private static final Set<String> HOME = Set.of("home", "nas", "ddns", "dyn", "dyndns", "router", "lan", "vpn");
    /** Services that give a home connection a name, or a tunnel into one. */
    private static final List<String> DYNAMIC = List.of(
            "3322.org", "f3322.net", "f3322.org", "8800.org", "8866.org", "2288.org", "6600.org", "7766.org", "9966.org", "pubyun.com",
            "oicp.net", "oicp.io", "oicp.vip", "vicp.net", "vicp.cc", "vicp.io", "vicp.co", "vicp.fun", "gicp.net", "xicp.net", "xicp.cn", "xicp.io",
            "zicp.net", "zicp.vip", "zicp.fun", "eicp.net", "eicp.vip", "wicp.net", "wicp.vip", "iok.la", "imwork.net", "51vip.biz", "51mypc.cn", "picp.net", "picp.vip",
            "tpddns.cn", "ddnsto.com", "asuscomm.com", "asuscomm.cn", "synology.me", "myds.me", "i234.me", "diskstation.me", "diskstation.org",
            "dscloud.me", "dscloud.biz", "dscloud.mobi", "dsmynas.com", "dsmynas.net", "dsmynas.org", "familyds.com", "familyds.net", "familyds.org",
            "quickconnect.to", "quickconnect.cn", "myqnapcloud.com", "myqnapcloud.cn", "mynetname.net", "fnos.net", "5ddd.com",
            "ddns.net", "ddns.me", "ddns.org", "dyndns.org", "dyndns.info", "dnsalias.com", "dnsalias.net", "homeip.net", "homelinux.org", "no-ip.org", "no-ip.biz", "no-ip.info",
            "hopto.org", "zapto.org", "sytes.net", "serveftp.com", "servehttp.com", "myftp.org", "myvnc.com", "redirectme.net", "webhop.me",
            "duckdns.org", "dynu.net", "dynv6.net", "dns.army", "dns.navy", "v6.army", "v6.navy", "v6.rocks", "freeddns.org", "mywire.org", "tplinkdns.com", "myfritz.net", "x3322.net", "x3322.org", "luyouxia.net", "bounceme.net", "gotdns.ch", "mooo.com", "nsupdate.info", "freemyip.com", "nip.io", "sslip.io", "xip.io",
            "ngrok.io", "ngrok.app", "ngrok.dev", "ngrok-free.app", "ngrok-free.dev", "trycloudflare.com", "cfargotunnel.com", "loca.lt", "ts.net",
            "cpolar.cn", "cpolar.top", "cpolar.io", "natappfree.cc", "natapp1.cc", "nat123.net", "nat123.cc", "vaiwan.com", "vaiwan.cn", "natfrp.cloud", "sakurafrp.com");

    private AddressSafety() {
    }

    /** One word for what keeps the address here, "" when it may be offered. The word is all the log is told. */
    public static String problem(String address) {
        if (address == null || address.isEmpty()) return "empty";
        if (!address.regionMatches(true, 0, "http://", 0, 7) && !address.regionMatches(true, 0, "https://", 0, 8)) return "scheme";
        if (address.length() > MAX_LENGTH) return "length";
        for (int i = 0; i < address.length(); i++) {
            char c = address.charAt(i);
            if (c <= ' ' || c == '\\' || c == '"' || c == '<' || c == '>' || c == 0x7f || c > 0x7f && !name(c)) return "malformed";
        }
        // Many public configurations are read through a proxy: https://proxy/https://host/path. Each address in it
        // is judged; an encoded one is not taken apart, and its ':' is refused below.
        int inner = address.toLowerCase(Locale.ROOT).indexOf("://", address.indexOf("://") + 3);
        if (inner > 0) {
            int start = address.toLowerCase(Locale.ROOT).lastIndexOf("http", inner);
            if (start <= 0 || !address.substring(start, inner).matches("(?i)https?") || address.charAt(start - 1) != '/') return "nested";
            String outside = problem(address.substring(0, start));
            return outside.isEmpty() ? problem(address.substring(start)) : outside;
        }
        Matcher parts = ADDRESS.matcher(address);
        if (!parts.matches()) return "malformed";
        if (parts.group(2).indexOf('@') >= 0) return "login";
        if (parts.group(5) != null) return "fragment";
        String host = host(parts.group(2));
        if (host == null) return "malformed";
        String where = where(host);
        if (!where.isEmpty()) return where;
        if (parts.group(4) != null && !harmless(parts.group(4).substring(1))) return "query";
        return path(parts.group(3), host.endsWith(".jsdelivr.net")) ? "" : "path";
    }

    /** Letters of an address a person reads: anything else outside ASCII may look like something it is not. */
    private static boolean name(char c) {
        return han(c) || c == '。' || c == '．';
    }

    private static boolean han(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
    }

    /** The host as the network knows it, null when it is none. */
    private static String host(String authority) {
        String host = authority.replaceFirst(":\\d{1,5}$", "");
        try {
            // An IPv6 address keeps its brackets: told apart below.
            return host.startsWith("[") ? host : IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "" for a host anybody can reach under a name of its own. */
    private static String where(String host) {
        if (host.isEmpty() || host.startsWith(".") || host.endsWith(".") || host.contains("..")) return "malformed";
        if (host.startsWith("[")) return "ip";
        String[] labels = host.split("\\.");
        String last = labels[labels.length - 1];
        // "192.168.1.2", and the short and hexadecimal forms that still are an address.
        if (last.matches("\\d+|0x[0-9a-f]*")) return "ip";
        if (labels.length < 2 || LOCAL.contains(last)) return "lan";
        if (!last.matches("[a-z]{2,}|xn--[a-z0-9-]+")) return "malformed";
        for (String service : DYNAMIC) if (host.equals(service) || host.endsWith("." + service)) return "dynamic";
        for (int i = 0; i < labels.length - 1; i++) {
            if (HOME.contains(labels[i]) || labels[i].contains("ddns")) return "dynamic";
            // The name somebody registered is public; what stands before it can be a customer's own code.
            if (i < labels.length - 2 && !readable(IDN.toUnicode(labels[i]), true)) return "host";
        }
        return "";
    }

    private static boolean harmless(String query) {
        for (String pair : query.split("&", -1)) {
            if (pair.isEmpty() && query.isEmpty()) continue;
            int equals = pair.indexOf('=');
            if (equals < 0 || !PARAMETERS.contains(pair.substring(0, equals).toLowerCase(Locale.ROOT)) || !VALUE.matcher(pair.substring(equals + 1)).matches()) return false;
        }
        return true;
    }

    private static boolean path(String path, boolean tagged) {
        int digits = 0;
        for (String raw : path.split("/")) {
            if (raw.isEmpty()) continue;
            String segment;
            try {
                segment = URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8.name());
            } catch (Exception e) {
                return false;
            }
            // jsDelivr writes a repository's branch behind it: /gh/owner/repository@main/file.json
            if (tagged && segment.indexOf('@') > 0) segment = segment.replaceFirst("@", "-");
            if (!readable(segment, false)) return false;
            digits += digits(segment);
        }
        return digits <= 8;
    }

    private static int digits(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) if (digit(text.charAt(i))) count++;
        return count;
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean letter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    /** Words, a version or a date: nothing that reads like a code, a token or somebody's number. */
    private static boolean readable(String segment, boolean label) {
        if (segment.length() > 40) return false;
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (!letter(c) && !digit(c) && !han(c) && "._-~()".indexOf(c) < 0) return false;
        }
        for (String word : PRIVATE_HAN) if (segment.contains(word)) return false;
        int dot = segment.lastIndexOf('.');
        if (dot > 0 && EXTENSIONS.contains(segment.substring(dot + 1).toLowerCase(Locale.ROOT))) segment = segment.substring(0, dot);
        // Cut into groups (ab12-cd34-ef56) a code is one all the same.
        if (digits(segment) > 4 || switches(segment.replaceAll("[^A-Za-z0-9]", "")) > 3) return false;
        for (String part : segment.split("[^A-Za-z0-9]+")) {
            if (part.isEmpty() || WORDS.contains(part.toLowerCase(Locale.ROOT))) continue;
            // Numbered or run together they are the same words: user12, vip8, myToken, mytoken.
            for (String name : part.split("[0-9]+|(?<=[a-z])(?=[A-Z])")) if (PRIVATE.contains(name.toLowerCase(Locale.ROOT))) return false;
            for (String name : PRIVATE_PARTS) if (part.toLowerCase(Locale.ROOT).contains(name)) return false;
            String number = part.replaceAll("[^0-9]", "");
            if (!number.isEmpty() && !label && !number(number)) return false;
            if (switches(part) > 1 || !word(part.replaceAll("[0-9]", ""))) return false;
        }
        return true;
    }

    /** One or two digits, a year, or the month and day configurations are named after (0827.json). */
    private static boolean number(String digits) {
        return digits.length() <= 2 || digits.matches("20[0-3]\\d|(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])");
    }

    /** How often letters give way to digits or digits to letters: tv2024 once, a8f3k2 five times. */
    private static int switches(String text) {
        int count = 0;
        for (int i = 1; i < text.length(); i++) if (digit(text.charAt(i)) != digit(text.charAt(i - 1))) count++;
        return count;
    }

    /**
     * Letters that can be said, or a short abbreviation; CatVodSpider and hjdhnx are such, AiQxYzWq is not, nor is
     * kqzvbaxwmn: a code of letters alone has too few vowels, or goes on for longer than names do.
     */
    private static boolean word(String letters) {
        if (letters.length() > 20) return false;
        int humps = 0, run = 0, vowels = 0, consonants = 0, most = 0;
        for (int i = 0; i < letters.length(); i++) {
            char c = letters.charAt(i);
            if (i > 0 && Character.isUpperCase(c) && Character.isLowerCase(letters.charAt(i - 1))) {
                humps++;
                run = 0;
            }
            if (++run > 14) return false;
            boolean vowel = "aeiouyAEIOUY".indexOf(c) >= 0;
            if (vowel) vowels++;
            consonants = vowel ? 0 : consonants + 1;
            most = Math.max(most, consonants);
        }
        if (letters.length() < 5) return true;
        if (humps > 3 || humps * 4 > letters.length()) return false;
        return letters.length() < 8 ? most <= 6 : most <= 4 && vowels * 4 >= letters.length();
    }
}
