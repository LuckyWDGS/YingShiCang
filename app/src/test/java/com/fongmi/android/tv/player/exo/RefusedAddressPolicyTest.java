package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RefusedAddressPolicyTest {

    @Test
    public void aServersRefusalIsTakenAtItsWord() {
        for (int status : new int[]{401, 403, 404, 410, 451}) assertTrue("" + status, RefusedAddressPolicy.isRefusal("cdn.example.com", status));
    }

    @Test
    public void whatMayPassIsAskedAgain() {
        for (int status : new int[]{200, 400, 405, 408, 409, 416, 425, 429, 500, 502, 503, 504}) assertFalse("" + status, RefusedAddressPolicy.isRefusal("cdn.example.com", status));
        assertFalse(RefusedAddressPolicy.isRefusal(new java.net.SocketTimeoutException()));
        assertFalse(RefusedAddressPolicy.isRefusal((Throwable) null));
    }

    /** The source plugin's own server: its errors are often those of a moment (Xiaomi TV 2026-11-14). */
    @Test
    public void aServerOnThisDeviceIsAskedAgain() {
        for (String host : new String[]{"127.0.0.1", "localhost", "::1"}) assertFalse(host, RefusedAddressPolicy.isRefusal(host, 404));
        assertFalse(RefusedAddressPolicy.isRefusal(null, 404));
    }
}
