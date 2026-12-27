package com.fongmi.android.tv.follow;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;
import java.util.Map;

public class FollowNoticeTest {

    private static final Map<String, String> NAMES = Map.of("a", "庆余年第一季", "b", "繁花", "c", "重返90");

    @Test
    public void oneLineSaysWhatIsNew() {
        assertEquals("《繁花》有更新了", FollowNotice.text(NAMES, List.of("b"), Map.of()));
        assertEquals("《繁花》等 2 部有更新", FollowNotice.text(NAMES, List.of("b", "a"), Map.of()));
        assertEquals("《庆余年》出第2季了", FollowNotice.text(NAMES, List.of(), Map.of("a", 2)));
        assertEquals("《重返90》出第2季了", FollowNotice.text(NAMES, List.of(), Map.of("c", 2)));
        assertEquals("one title with both is one title", "《庆余年》出第2季了", FollowNotice.text(NAMES, List.of("a"), Map.of("a", 2)));
        assertEquals("《庆余年》出第2季了，另有 2 部有更新", FollowNotice.text(NAMES, List.of("b", "c"), Map.of("a", 2)));
    }
}
