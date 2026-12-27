package com.fongmi.android.tv.maintenance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class UploadAddressTest {

    private static final String ADDRESS = "http://www.天天影视.com/小米/tv.json?v=2";

    @Test
    public void aPublicAddressGoesAlongCharacterForCharacter() {
        UploadAddress sent = UploadAddress.of(ADDRESS);
        assertEquals("now\tconfig_address\turl=" + ADDRESS + "\n", sent.line("now"));
        assertEquals("attached", sent.fact());
        assertEquals("配置地址也一起发给作者了。", sent.note());
    }

    @Test
    public void whatShouldNotLeaveTheDeviceLeavesAWordAndTheUserIsTold() {
        for (String secret : new String[]{"https://example.com/tv?token=abcdef", "https://me:pass@example.com/tv.json", "https://example.com/user/a8f3k2/tv.json"}) {
            UploadAddress kept = UploadAddress.of(secret);
            assertEquals(secret, "", kept.line("now"));
            assertEquals("kept:" + AddressSafety.problem(secret), kept.fact());
            assertEquals("配置地址里可能带有个人口令，没有附上。", kept.note());
        }
        for (String home : new String[]{"http://192.168.1.8/tv.json", "http://1.2.3.4:5678/tv.json", "file://storage/tv.json", "http://box.duckdns.org/tv.json"}) {
            UploadAddress kept = UploadAddress.of(home);
            assertEquals(home, "", kept.line("now"));
            assertEquals("kept:" + AddressSafety.problem(home), kept.fact());
            assertEquals("配置地址可能指向本机、局域网或家里的网络，没有附上。", kept.note());
        }
    }

    @Test
    public void withoutAConfigurationThereIsNothingToSay() {
        assertSame(UploadAddress.NONE, UploadAddress.of(""));
        assertSame(UploadAddress.NONE, UploadAddress.of(null));
        assertEquals("", UploadAddress.NONE.line("now"));
        assertEquals("", UploadAddress.NONE.fact());
        assertEquals("", UploadAddress.NONE.note());
    }
}
