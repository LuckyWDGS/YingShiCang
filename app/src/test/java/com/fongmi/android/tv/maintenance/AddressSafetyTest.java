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
        kept("nested", "https://example.com/tv?url=https://example.org/tv", "https://example.com/ftp://example.org/tv");
    }

    @Test
    public void whatIsNotOnThePublicNetworkIsKept() {
        kept("scheme", "file:///storage/emulated/0/TV/a b.json", "assets://tv.json", "/sdcard/tv.json", "clan://localhost/tv.json");
        kept("lan", "http://localhost:9978/tv", "http://nas:5000/tv", "http://box.local/tv", "http://tv.lan", "http://a.home.arpa/tv");
        kept("ip", "http://192.168.1.8/tv", "http://8.8.8.8/tv", "http://127.1/tv", "http://0x7f000001/tv", "http://2130706433/tv", "http://[2001:db8::1]:80/tv", "http://192。168。1。8/tv");
        kept("dynamic", "http://me.ddns.net:8080/tv", "https://abc.synology.me/tv", "http://me.oicp.net/tv", "http://nas.example.com/tv", "http://home.example.com/tv",
                "http://myddns.example.com/tv", "http://1-2-3-4.nip.io/tv", "https://quiet-fox.trycloudflare.com/tv",
                "http://me.tplinkdns.com/tv", "http://me.x3322.net/tv", "http://me.myfritz.net/tv", "http://me.dns.army/tv");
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
    }
}
