package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ExternalControlTest {

    @Test
    public void anOrdinaryPressOnTheRemoteIsNotLogged() {
        assertNull(ExternalControl.keyDetail("KEYCODE_DPAD_CENTER", false, false, "VideoActivity"));
        assertNull(ExternalControl.keyDetail("KEYCODE_BACK", false, false, "HomeActivity"));
    }

    @Test
    public void aMediaKeyIsLoggedFromAnyDevice() {
        assertEquals("via=key key=MEDIA_PAUSE dev=device screen=VideoActivity",
                ExternalControl.keyDetail("KEYCODE_MEDIA_PAUSE", true, false, "VideoActivity"));
        assertEquals("via=key key=MEDIA_NEXT dev=virtual screen=VideoActivity",
                ExternalControl.keyDetail("KEYCODE_MEDIA_NEXT", true, true, "VideoActivity"));
    }

    @Test
    public void menuIsLoggedFromARealRemoteToo() {
        assertEquals("via=key key=MENU dev=device screen=HomeActivity", ExternalControl.keyDetail("KEYCODE_MENU", false, false, "HomeActivity"));
        assertEquals("via=key key=MENU dev=virtual screen=HomeActivity", ExternalControl.keyDetail("KEYCODE_MENU", false, true, "HomeActivity"));
    }

    @Test
    public void aRemoteKeyAnotherAppInjectedIsLogged() {
        // An assistant "pressing OK" for the user: the key comes from no device.
        assertEquals("via=key key=DPAD_CENTER dev=virtual screen=VideoActivity",
                ExternalControl.keyDetail("KEYCODE_DPAD_CENTER", false, true, "VideoActivity"));
        assertEquals("via=key key=1234 dev=virtual screen=", ExternalControl.keyDetail("1234", false, true, ""));
    }

    @Test
    public void aKeyTheSystemCouldNotNameIsNotLogged() {
        // A Sony BRAVIA sends these from a virtual device all the time; they filled its log.
        assertNull(ExternalControl.keyDetail("KEYCODE_UNKNOWN", false, true, "HomeActivity"));
        assertNull(ExternalControl.keyDetail("KEYCODE_UNKNOWN", false, false, "HomeActivity"));
    }

    @Test
    public void onlyControlSearchAndPushRequestsAreLoggedAndNeverTheirWords() {
        assertEquals("via=http do=control type=pause from=lan", ExternalControl.httpDetail("control", "pause", "192.168.1.20"));
        assertEquals("via=http do=control type=next from=local", ExternalControl.httpDetail("control", "next", "127.0.0.1"));
        assertEquals("via=http do=control type=other from=lan", ExternalControl.httpDetail("control", "http://x/y?z", "10.0.0.2"));
        assertEquals("via=http do=control type=other from=lan", ExternalControl.httpDetail("control", null, "10.0.0.2"));
        assertEquals("via=http do=search from=lan", ExternalControl.httpDetail("search", "anything", "192.168.1.20"));
        assertEquals("via=http do=push from=local", ExternalControl.httpDetail("push", null, null));
        // What plugins tell the app all day is not control from outside.
        assertNull(ExternalControl.httpDetail("refresh", "detail", "127.0.0.1"));
        assertNull(ExternalControl.httpDetail("danmaku", null, "127.0.0.1"));
        assertNull(ExternalControl.httpDetail(null, null, "127.0.0.1"));
    }

    @Test
    public void aPackageNameIsKeptAndAnythingElseIsNot() {
        assertEquals("com.xiaomi.voicecontrol", ExternalControl.pkg("com.xiaomi.voicecontrol"));
        assertEquals("android.media.session.MediaController", ExternalControl.pkg("android.media.session.MediaController"));
        assertEquals("?", ExternalControl.pkg(null));
        assertEquals("?", ExternalControl.pkg("http://example.com/a b"));
        assertEquals("?", ExternalControl.pkg("x".repeat(81)));
    }
}
