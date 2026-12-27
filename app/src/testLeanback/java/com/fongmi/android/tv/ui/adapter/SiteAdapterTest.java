package com.fongmi.android.tv.ui.adapter;

import com.fongmi.android.tv.bean.Site;
import com.google.gson.Gson;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SiteAdapterTest {

    /** The list opened as many rows off as there are hidden sources before the home source, and OK took what stood there. */
    @Test
    public void theHomeSourceIsFoundAmongTheSourcesShown() {
        Site hidden = new Gson().fromJson("{\"key\":\"hidden\",\"name\":\"hidden\",\"hide\":1}", Site.class);
        Site first = site("first"), second = site("second"), home = site("home");
        List<Site> all = List.of(hidden, first, second, home);
        List<Site> shown = SiteAdapter.shown(all);
        assertEquals(List.of(first, second, home), shown);
        assertEquals(2, SiteAdapter.position(shown, home));
        assertEquals("One that is loaded again is another object", 1, SiteAdapter.position(shown, site("second")));
    }

    @Test
    public void aHomeSourceThatIsNotShownGivesTheFirstRow() {
        List<Site> shown = List.of(site("first"), site("second"));
        assertEquals(0, SiteAdapter.position(shown, site("hidden")));
        assertEquals(0, SiteAdapter.position(shown, new Site()));
        assertEquals(0, SiteAdapter.position(List.of(), site("home")));
    }

    /** The list of one configuration, open while another was put in place, made its source the home source of that one. */
    @Test
    public void aSourceOfAnotherConfigurationIsNotTheOneInUse() {
        Site shown = site("home");
        assertTrue(SiteAdapter.isCurrent(List.of(site("first"), shown), shown));
        assertFalse("The same key in another configuration", SiteAdapter.isCurrent(List.of(site("first"), site("home")), shown));
        assertFalse(SiteAdapter.isCurrent(List.of(), shown));
    }

    private static Site site(String key) {
        return Site.get(key, key);
    }
}
