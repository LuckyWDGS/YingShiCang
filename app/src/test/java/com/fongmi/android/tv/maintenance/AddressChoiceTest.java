package com.fongmi.android.tv.maintenance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AddressChoiceTest {

    private static final String ADDRESS = "http://www.天天影视.com/小米/tv.json?v=2";

    @Test
    public void onlyAYesPutsTheAddressShownIntoTheUpload() {
        AddressChoice shown = AddressChoice.of(ADDRESS);
        assertTrue(shown.asks());
        assertEquals(ADDRESS, shown.address());
        assertEquals("", shown.line("now"));
        assertEquals("declined", shown.fact());
        assertEquals("", shown.note());
        AddressChoice sent = shown.attached();
        assertEquals("now\tconfig_address\turl=" + ADDRESS + "\n", sent.line("now"));
        assertEquals("attached", sent.fact());
        assertEquals("配置地址也一起发给作者了。", sent.note());
        // The one that was shown is not changed by the answer.
        assertFalse(shown.isAttached());
    }

    @Test
    public void whatShouldNotLeaveTheDeviceIsNeitherAskedAboutNorSent() {
        AddressChoice secret = AddressChoice.of("https://example.com/tv?token=abcdef");
        assertFalse(secret.asks());
        assertEquals("", secret.address());
        assertEquals("query", secret.kept());
        assertEquals("kept:query", secret.fact());
        assertEquals("配置地址里可能带有个人口令，没有附上。", secret.note());
        assertEquals("", secret.attached().line("now"));
        AddressChoice home = AddressChoice.of("http://192.168.1.8/tv.json");
        assertEquals("kept:ip", home.fact());
        assertEquals("配置地址可能指向本机、局域网或家里的网络，没有附上。", home.note());
        assertEquals("", home.attached().line("now"));
    }

    @Test
    public void withoutAConfigurationThereIsNothingToSay() {
        assertSame(AddressChoice.NONE, AddressChoice.of(""));
        assertSame(AddressChoice.NONE, AddressChoice.of(null));
        assertEquals("", AddressChoice.NONE.fact());
        assertEquals("", AddressChoice.NONE.note());
        assertEquals("", AddressChoice.NONE.attached().line("now"));
    }
}
