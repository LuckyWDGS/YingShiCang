package com.fongmi.android.tv.maintenance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

/** Made-up addresses in the shapes public and private configurations have. */
public class AddressSafetyTest {

    private static void offered(String... addresses) {
        for (String address : addresses) assertEquals(address, "", AddressSafety.problem(address));
    }

    private static void kept(String kind, String... addresses) {
        for (String address : addresses) assertEquals(address, kind, AddressSafety.problem(address));
    }

    @Test
    public void publicAddressesAreOffered() {
        offered("http://tv.example.com", "https://example.com/tv", "https://box.example.cc/box/m.json", "http://www.天天影视.com/tv",
                "http://xn--z7x900a.com", "http://example.fun:63/小米/DEMO.json", "https://7213.example.vip/%E5%B0%8F%E7%B1%B3",
                "https://raw.githubusercontent.com/CatVodSpider/TVBox/refs/heads/main/0827.json", "https://gitlab.com/someone/tvbox/-/raw/main/tv1.json?ref_type=heads",
                "https://gitee.com/someone/tvbox/raw/master/tvbox2024.json", "https://cdn.jsdelivr.net/gh/someone/tvbox@main/m3u8/index.js",
                "https://example.com/box/v1.2.3/api.json?v=2", "https://example.com/tv?type=json&raw=true", "https://example.com/tv?",
                "https://raw.githubusercontent.com/CatVodTVOfficial/TVBoxOSC/main/tv.json", "https://gh-proxy.com/raw.githubusercontent.com/gaotianliuyun/hjdhnx/master/subject.json",
                "https://example.com/zhongzhuang/fantaiying.txt", "https://example.com/Yoursmile7/tvboxconfig.json");
    }

    /** Whatever the name: k, code, pin and sig are as good a key as token. */
    @Test
    public void aQueryIsKeptUnlessItOnlyChoosesAForm() {
        kept("query", "https://example.com/tv?token=abc", "https://example.com/tv?k=abc", "https://example.com/tv?code=1234", "https://example.com/tv?pin=1",
                "https://example.com/tv?sig=x", "https://example.com/tv?AbCdEf", "https://example.com/tv?v=2&u=me", "https://example.com/tv?v=a8f3k2d9",
                "https://example.com/tv?type=sk%2D12", "https://example.com/tv?ref=0123456789", "https://example.com/tv?v=2&",
                "https://example.com/tv?v=kqxzwvbn", "https://example.com/tv?type=KQXZWVBN");
    }

    @Test
    public void aCodeInThePathIsKept() {
        kept("path", "https://example.com/a8f3k2d9e1/tv.json", "https://example.com/12345678/", "https://example.com/8888/tv.json", "https://example.com/u/zhang8812/tv",
                "https://example.com/0f8fad5b-d9cb-469f-a165-70867728950e", "https://example.com/ab12-cd34-ef56/tv.json", "https://example.com/12-34-56/tv.json", "https://example.com/a1b2c3.json",
                "https://gist.githubusercontent.com/someone/d41d8cd98f00b204e9800998ecf8427e/raw/tv.json", "https://example.com/eyJhbGciOiJIUzI1NiJ9.eyJzdWIi.c2ln",
                "https://example.com/token/tv.json", "https://example.com/vip/tv.json", "https://example.com/sub/tv", "https://example.com/私人线路.json",
                "https://example.com/会员/小王", "https://example.com/AiQxYzWq", "https://example.com/tv;id=2", "https://example.com/tv%20box", "https://example.com/%2561",
                "https://example.com/%zz", "https://example.com/https%3A%2F%2Fme%3Aword%40host.com", "https://example.com/bWU6c2VjcmV0", "https://example.com/a@b/tv.json",
                "https://example.com/0812/0923/1011/tv.json");
    }

    /** user12 says whose it is as well as user/12 does. */
    @Test
    public void aPrivateWordIsFoundWithANumberOrInsideAnother() {
        kept("path", "https://example.com/user12/tv.json", "https://example.com/vip8/tv.json", "https://example.com/uid7.json", "https://example.com/myToken/tv.json",
                "https://example.com/userKey/tv.json", "https://example.com/mytoken/tv.json", "https://example.com/MYSECRET.json");
        kept("host", "https://vip1.example.com/tv", "https://usertoken.example.com/tv");
    }

    /** What follows such a word is somebody's, however short and readable it is. */
    @Test
    public void theWordsForAKeyAreKnownInEnglishPinyinAndBothFormsOfChinese() {
        for (String word : new String[]{"accesskey", "access", "bearer", "credential", "credentials", "jwt", "cdk", "cdkey", "license", "licence", "activation", "invite", "card",
                "kami", "mima", "dingyue", "huiyuan", "yonghu", "accessKey", "kami88", "mydingyue", "密碼", "卡密", "秘钥", "私鑰", "验证码", "密匙", "令牌", "激活", "激活碼", "注册码", "邀请", "专属", "付费", "账户", "帐户",
                "會員", "賬號", "帳號", "賬戶", "帳戶", "訂閱", "授權", "用戶", "個人", "專屬", "付費", "金鑰", "提取码", "访问码", "pswd", "beArer", "ToKen", "tiquma", "mypswd"})
            kept("path", "https://example.com/" + word + "/rose/tv.json");
        // The files a public configuration is made of.
        offered("https://example.com/cards/tv.json", "https://example.com/影视/tv.json", "https://example.com/box/live.txt");
    }

    /** A day is a version anybody can read; the same digits under another name, or no day at all, are a number of somebody's. */
    @Test
    public void aCharsetAndADayAreNoKey() {
        offered("https://example.com/tv.json?charset=utf-8", "https://example.com/tv.json?charset=UTF8", "https://example.com/tv.json?charset=gbk", "https://example.com/tv.json?charset=gb2312",
                "https://example.com/tv.json?v=20261226", "https://example.com/tv.json?v=20320229&charset=utf-8", "https://example.com/20261226.json", "https://example.com/box8/20310101.txt");
        kept("query", "https://example.com/tv.json?charset=rose", "https://example.com/tv.json?type=utf-8", "https://example.com/tv.json?type=20261226", "https://example.com/tv.json?ver=20261226",
                "https://example.com/tv.json?v=20261301", "https://example.com/tv.json?v=20270229", "https://example.com/tv.json?v=20251226a", "https://example.com/tv.json?v=20411226", "https://example.com/tv.json?v=2026122");
        kept("path", "https://example.com/20261226/tv.json", "https://example.com/20261226", "https://example.com/20261301.json", "https://example.com/a20261226.json", "https://example.com/20261226.tv");
    }

    /** Letters alone can be a code too: too few vowels for a word, or longer than any name. */
    @Test
    public void aCodeOfLettersInThePathIsKept() {
        kept("path", "https://example.com/kqzvbaxwmn/tv.json", "https://example.com/KQZVBAXWMN/tv.json", "https://example.com/mzakwertopqlibnd/tv.json", "https://example.com/tzbakwxdfeqm.json");
    }

    @Test
    public void aLoginOrAFragmentIsKept() {
        kept("login", "https://me:word@example.com/tv", "https://me@example.com/tv", "https://ghp_abc@raw.githubusercontent.com/a/b/main/tv.json");
        kept("fragment", "https://example.com/tv#key=1", "https://example.com/tv#");
    }

    /** https://proxy/https://…: the address inside is judged by the same rules, as deep as it goes. */
    @Test
    public void anAddressInsideAnAddressIsJudgedToo() {
        offered("https://ghproxy.net/https://raw.githubusercontent.com/someone/tvbox/main/tv.json");
        kept("login", "https://ghproxy.net/https://ghp_abc@raw.githubusercontent.com/someone/tvbox/main/tv.json");
        kept("query", "https://ghproxy.net/https://example.com/tv?key=1");
        kept("lan", "https://ghproxy.net/http://nas/tv.json");
        kept("ip", "https://ghproxy.net/https://ghproxy.net/http://10.0.0.8/tv.json");
        kept("path", "https://example.com/token/https://raw.githubusercontent.com/someone/tvbox/main/tv.json");
        kept("path", "https://example.com/20261226.json/https://example.org/kqxzwvbnm");
        kept("nested", "https://example.com/tv?url=https://example.org/tv", "https://example.com/ftp://example.org/tv");
    }

    @Test
    public void aHostWrittenIntoThePathIsJudgedToo() {
        kept("dynamic", "https://proxy.example.com/box.duckdns.org/tv.json", "https://proxy.example.com/Box.DuckDNS.org./tv.json", "https://proxy.example.com/me.synology.me:5000/tv.json",
                "https://proxy.example.com/raw/nas.example.com/tv.json", "https://example.com/box.duckdns.org.json", "https://proxy.example.com/box.dyndns.org.json");
        kept("ip", "https://proxy.example.com/10.0.0.1/tv.json", "https://proxy.example.com/8.8.8.8/tv.json", "https://proxy.example.com/8.8.8.8:80/tv.json", "https://proxy.example.com/8%2E8.8.8/tv.json", "https://proxy.example.com/10.1/tv.json", "https://proxy.example.com/192.168.8/tv.json");
        kept("lan", "https://proxy.example.com/fritz.box/tv.json", "https://proxy.example.com/box.local/tv.json", "https://proxy.example.com/localhost/tv.json", "https://proxy.example.com/localhost:9978/tv.json", "http://my.keenetic.net/tv.json", "https://example.com/my.keenetic.net.json", "https://example.com/fritz.box.json");
        offered("https://proxy.example.com/raw.example.org/tv.json", "https://example.com/home.json", "https://example.com/nas.txt", "https://example.com/nas.tv.json", "https://example.com/tv.example.json", "https://example.com/v1.2.3/tv.json", "https://example.com/nas/tv.json");
    }

    @Test
    public void whatIsNotOnThePublicNetworkIsKept() {
        kept("scheme", "file:///storage/emulated/0/TV/a b.json", "assets://tv.json", "/sdcard/tv.json", "clan://localhost/tv.json");
        kept("lan", "http://localhost:9978/tv", "http://nas:5000/tv", "http://box.local/tv", "http://tv.lan", "http://a.home.arpa/tv",
                "http://fritz.box/tv.json", "http://nas.fritz.box/tv.json", "http://tplogin.cn/tv", "http://www.routerlogin.net/tv", "http://router.asus.com/tv", "http://homerouter.cpe/tv");
        kept("ip", "http://192.168.1.8/tv", "http://8.8.8.8/tv", "http://127.1/tv", "http://0x7f000001/tv", "http://2130706433/tv", "http://[2001:db8::1]:80/tv", "http://192。168。1。8/tv");
        kept("dynamic", "http://me.ddns.net:8080/tv", "https://abc.synology.me/tv", "http://me.oicp.net/tv", "http://nas.example.com/tv", "http://home.example.com/tv",
                "http://myddns.example.com/tv", "http://1-2-3-4.nip.io/tv", "https://quiet-fox.trycloudflare.com/tv",
                "http://me.tplinkdns.com/tv", "http://me.x3322.net/tv", "http://me.myfritz.net/tv", "http://me.dns.army/tv");
        for (String service : new String[]{"servebeer.com", "servegame.com", "serveblog.net", "hopto.me", "viewdns.net", "onthewifi.com", "ddnsking.com", "ddnsfree.com", "ddnsgeek.com", "giize.com",
                "gleeze.com", "kozow.com", "ooguy.com", "theworkpc.com", "casacam.net", "accesscam.org", "camdvr.org", "webredirect.org", "chickenkiller.com", "crabdance.com", "ignorelist.com",
                "jumpingcrab.com", "strangled.net", "twilightparadox.com", "us.to", "dyndns.biz", "dyndns.tv", "homeftp.net", "homeunix.org", "selfip.com", "selfip.info", "gotdns.com", "serveo.net",
                "localhost.run", "pagekite.me", "playit.gg"})
            kept("dynamic", "https://box." + service + "/tv.json");
        offered("https://box.servebeers.com/tv.json");
    }

    /** The code of a customer can stand in the name of the host. */
    @Test
    public void aCodeInTheHostIsKept() {
        kept("host", "https://a8f3k2d9e1.example.com/tv", "https://service-ab12cd34-1250000000.example.com/tv", "https://token.example.com/tv");
        offered("https://9280.example.vip/tv.json", "https://888484.com/tv", "https://cdn.box8.example.com/tv.json");
    }

    @Test
    public void whatCannotBeReadIsKept() {
        kept("empty", "", null);
        kept("malformed", "https://example.com/a b", "https://example.com/a\nb", "https://example.com/a\u202eb", "https://example.com/\u0430", "http://１９２.１６８.１.８/tv", "https://", "http://a..com/tv", "http://.com/tv");
        kept("length", "https://example.com/" + "天".repeat(200));
        assertNotEquals("", AddressSafety.problem("https://example.com/" + "a/".repeat(30) + "1234567890"));
        for (String path : new String[]{"mypwd/rose/tv.json", "mycookie/rose/tv.json"}) assertEquals("path", AddressSafety.problem("https://example.com/" + path));
        assertEquals("ip", AddressSafety.problem("https://example.com/8.8.8.8.json"));
        for (String path : new String[]{"8.8.8.8.json.gz", "10.1.json", "192.168.8.txt"}) assertEquals(path, "ip", AddressSafety.problem("https://example.com/" + path));
        for (String path : new String[]{"box.local.json", "box.local.yaml", "nas.lan.tar.gz"}) assertEquals(path, "lan", AddressSafety.problem("https://example.com/" + path));
    }
}
