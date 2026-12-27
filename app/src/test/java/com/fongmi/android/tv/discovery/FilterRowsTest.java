package com.fongmi.android.tv.discovery;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class FilterRowsTest {
    /** The rows of a tab as the panel gets them: without the adult scope, which is never a row. */
    private static List<String> keys(int tab) {
        return DiscoveryCatalog.groups(tab).stream().map(group -> group.key).filter(key -> !key.equals("content")).toList();
    }

    @Test public void eachTypeOfTelevisionHasItsOwnForms() {
        for (DiscoveryCatalog.Group group : DiscoveryCatalog.groups(5)) {
            if (!group.key.equals(FilterRows.TYPE)) continue;
            assertEquals(List.of("", "电视剧", "综艺"), group.options.stream().map(option -> option.value).toList());
        }
        assertNull(FilterRows.formOf(""));
        assertNull(FilterRows.formOf(null));
        for (String type : List.of("电视剧", "综艺")) {
            String key = FilterRows.formOf(type);
            assertTrue(FilterRows.isForm(key));
            assertTrue(keys(5).contains(key));
            // A form taken from that row leaves the type as it is, so the row does not change under the remote.
            DiscoveryCatalog.State state = new DiscoveryCatalog.State(5);
            state.select(FilterRows.TYPE, type);
            String form = DiscoveryCatalog.groups(5).stream().filter(group -> group.key.equals(key)).findFirst().orElseThrow().options.get(1).value;
            assertTrue(state.select(key, form));
            assertEquals(type, state.value(FilterRows.TYPE));
        }
        assertFalse(FilterRows.isForm(FilterRows.TYPE));
        assertFalse(FilterRows.isForm("genre"));
    }

    @Test public void theFormsStandRightUnderTheType() {
        List<String> keys = keys(5);
        int type = keys.indexOf(FilterRows.TYPE);
        assertEquals(0, type);
        assertTrue(FilterRows.isForm(keys.get(type + 1)));
        assertTrue(FilterRows.isForm(keys.get(type + 2)));
        assertFalse(FilterRows.isForm(keys.get(type + 3)));
    }

    @Test public void theTwoFormRowsTakeOnePlace() {
        assertEquals(7, keys(5).size());
        assertEquals(6, FilterRows.count(keys(5)));
        // One of the two alone, or none: a configuration may have forms for one type only.
        assertEquals(3, FilterRows.count(List.of("type", "tv_form", "region")));
        assertEquals(3, FilterRows.count(List.of("type", "show_form", "region")));
        assertEquals(2, FilterRows.count(List.of("type", "region")));
        assertEquals(keys(4).size(), FilterRows.count(keys(4)));
        assertEquals(0, FilterRows.count(List.of()));
        // 302dp: less than 70% of a phone's 442dp in landscape, so all six rows show there.
        assertEquals(302, FilterRows.height(6));
        assertTrue(FilterRows.height(6) <= 442 * 0.7f);
    }

    @Test public void theGreyLinePromisesNoTypeAndNamesTheOneWithoutForms() {
        assertEquals("选定类型后，可在这里再细分", FilterRows.note(""));
        assertEquals("选定类型后，可在这里再细分", FilterRows.note(null));
        assertEquals("当前片源暂时没有细分的综艺形式", FilterRows.note("综艺"));
        assertEquals("当前片源暂时没有细分的电视剧形式", FilterRows.note("电视剧"));
    }

    @Test public void goingBackToEarlierChoicesBringsBackThatTypesForms() {
        DiscoveryCatalog.State good = new DiscoveryCatalog.State(5), now = new DiscoveryCatalog.State(5);
        good.select("tv_form", "悬疑");
        now.select(FilterRows.TYPE, "综艺");
        assertEquals("show_form", FilterRows.formOf(now.value(FilterRows.TYPE)));
        now.restore(good.serialize());
        assertEquals("tv_form", FilterRows.formOf(now.value(FilterRows.TYPE)));
        now.restore(new DiscoveryCatalog.State(5).serialize());
        assertNull(FilterRows.formOf(now.value(FilterRows.TYPE)));
    }

    @Test public void aRowOpensWhereItsSelectedOptionShows() {
        assertEquals(0, FilterRows.scroll(0, 60, 800));
        assertEquals(0, FilterRows.scroll(700, 800, 800));
        // Partly or wholly out of sight: in the middle, with neighbours on both sides.
        assertEquals(550, FilterRows.scroll(700, 800, 400));
        assertEquals(401, FilterRows.scroll(701, 901, 800));
        // Before a layout everything is 0.
        assertEquals(0, FilterRows.scroll(0, 0, 0));
    }
}
