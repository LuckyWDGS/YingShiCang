package com.fongmi.android.tv.discovery;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;

import org.junit.Test;

import java.util.List;

/** Which sources 电视筛选 asks for 短剧: every one but that of 短剧漫剧, however it names its categories. */
public class SourceDiscoveryShortDramaTest {
    private static Site site(String api) {
        Site site = new Site();
        site.setApi(api);
        return site;
    }

    private static List<SourceDiscoveryPlanner.Category> categories(String api, String... names) {
        Result result = new Result();
        result.setTypes(java.util.Arrays.stream(names).map(name -> {
            Class type = new Class();
            type.setTypeId(name);
            type.setTypeName(name);
            return type;
        }).toList());
        return SourceDiscoveryRunner.categories(site(api), result);
    }

    private static DiscoveryCatalog.State state(String form) {
        DiscoveryCatalog.State state = new DiscoveryCatalog.State(5);
        state.select("tv_form", form);
        return state;
    }

    @Test public void theSourceOfTheOtherTabIsLeftAloneForThisChoiceOnly() {
        for (String api : List.of("csp_AiDj", "csp_AiDjGuard")) {
            assertFalse(SourceDiscoveryRunner.asks(state("短剧"), site(api)));
            assertTrue(SourceDiscoveryRunner.asks(state(""), site(api)));
            assertTrue(SourceDiscoveryRunner.asks(state("古装"), site(api)));
            assertTrue(SourceDiscoveryRunner.asks(new DiscoveryCatalog.State(4), site(api)));
        }
        for (String api : List.of("csp_WoGG", "https://example.com/api.php/provide/vod/", ""))
            assertTrue(SourceDiscoveryRunner.asks(state("短剧"), site(api)));
    }

    @Test public void itsCategoriesDoNotBringTheChoiceIntoTheRow() {
        for (String api : List.of("csp_AiDj", "csp_AiDjGuard"))
            assertFalse(found(categories(api, "AI漫剧", "AI短剧", "短剧")));
        assertTrue(found(categories("csp_WoGG", "电影", "短剧")));
        assertFalse(found(categories("csp_WoGG", "电影", "剧集", "短片")));
        assertEquals(List.of("短剧"), SourceDiscoveryPlanner.plan(state("短剧"), categories("csp_WoGG", "电影", "短剧", "剧集"), false)
                .stream().map(SourceDiscoveryPlanner.Query::categoryId).toList());
    }

    private static boolean found(List<SourceDiscoveryPlanner.Category> categories) {
        String key = SourceFilterReach.key("tv_form", "短剧");
        boolean early = SourceFilterReach.early(5, List.of(categories)).contains(key);
        assertEquals(early, SourceFilterReach.of(5, List.of(categories)).contains(key));
        return early;
    }
}
