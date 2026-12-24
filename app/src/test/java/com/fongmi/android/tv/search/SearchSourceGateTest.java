package com.fongmi.android.tv.search;

import com.fongmi.android.tv.bean.Site;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SearchSourceGateTest {
    // The configuration in place: how often one was loaded, and its address.
    private long revision = 1;
    private String address = "一";
    private final List<String> told = new ArrayList<>();

    private SearchSourceGate gate(java.util.function.Supplier<List<Site>> sites) {
        return new SearchSourceGate(sites, () -> revision, () -> address);
    }

    /** What the page does before the sources are asked again: it lets go of the cards of a configuration replaced. */
    private void ended(SearchSourceGate gate) {
        gate.searchEnded(false, replaced -> told.add(replaced ? "replaced" : "same"));
    }

    /** As ended, every source having answered. */
    private void finished(SearchSourceGate gate) {
        gate.searchEnded(true, replaced -> told.add(replaced ? "replaced" : "same"));
    }

    @Test public void coldSearchUsesConfiguredSourcesOnceTheyBecomeReady() {
        AtomicReference<List<Site>> config = new AtomicReference<>(List.of());
        SearchSourceGate gate = gate(config::get);
        List<List<Site>> searches = new ArrayList<>();
        Site enabled = new Site(), disabled = new Site().setSearchable(false);

        gate.search(searches::add);
        assertTrue(gate.isWaitingForConfig());
        assertEquals(List.of(List.of()), searches);
        config.set(List.of(enabled, disabled));
        gate.configReady();
        gate.configReady();

        assertFalse(gate.isWaitingForConfig());

        assertEquals(List.of(List.of(), List.of(enabled)), searches);
        assertFalse(disabled.isSearchable());
    }

    @Test public void disabledSourcesAndWarmSearchAreNotRestartedByConfigEvents() {
        AtomicReference<List<Site>> config = new AtomicReference<>(List.of(new Site().setSearchable(false)));
        SearchSourceGate gate = gate(config::get);
        List<List<Site>> searches = new ArrayList<>();

        gate.search(searches::add);
        config.set(List.of(new Site()));
        gate.configReady();
        assertEquals(List.of(List.of()), searches);

        gate.search(searches::add);
        gate.configReady();
        assertEquals(2, searches.size());
        assertEquals(1, searches.get(1).size());
    }

    @Test public void latestKeywordReplacesPendingSearchAndLeavingCancelsIt() {
        AtomicReference<List<Site>> config = new AtomicReference<>(List.of());
        SearchSourceGate gate = gate(config::get);
        List<String> searches = new ArrayList<>();
        gate.search(sites -> searches.add("old:" + sites.size()));
        gate.search(sites -> searches.add("latest:" + sites.size()));
        config.set(List.of(new Site()));
        gate.configReady();
        assertEquals(List.of("old:0", "latest:0", "latest:1"), searches);

        config.set(List.of());
        gate.search(sites -> searches.add("closed:" + sites.size()));
        gate.cancel();
        config.set(List.of(new Site()));
        gate.configReady();
        assertEquals(List.of("old:0", "latest:0", "latest:1", "closed:0"), searches);
    }

    @Test public void failedConfigCompletionIsConsumedWithoutRetryLoop() {
        SearchSourceGate gate = gate(List::of);
        List<List<Site>> searches = new ArrayList<>();
        gate.search(searches::add);
        gate.configReady();
        gate.configReady();
        assertEquals(List.of(List.of(), List.of()), searches);
    }

    /** A phone has the configuration loaded anew at 搜索(12/80): the search ended there and the page stayed as it was. */
    @Test public void aSearchCutShortByTheConfigurationLoadedAnewIsStartedAgain() {
        Site before = new Site(), after = new Site(), disabled = new Site().setSearchable(false);
        AtomicReference<List<Site>> config = new AtomicReference<>(List.of(before));
        SearchSourceGate gate = gate(config::get);
        List<List<Site>> searches = new ArrayList<>();
        gate.search(searches::add);
        revision++;
        config.set(List.of(after, disabled));
        ended(gate);
        assertEquals("the cards found so far stay", List.of("same"), told);
        assertEquals(2, searches.size());
        assertEquals("the sources there now", 1, searches.get(1).size());
        assertTrue(after == searches.get(1).get(0));
        ended(gate);
        assertEquals("that one has heard from every source", 2, searches.size());
        revision++;
        ended(gate);
        assertEquals("cut short as well", 3, searches.size());
    }

    @Test public void aSearchCutShortByAnotherConfigurationStartsAfresh() {
        SearchSourceGate gate = gate(() -> List.of(new Site()));
        List<String> order = new ArrayList<>();
        gate.search(sites -> order.add("search"));
        revision++;
        address = "二";
        gate.searchEnded(false, replaced -> order.add(replaced ? "cards go" : "cards stay"));
        assertEquals(List.of("search", "cards go", "search"), order);
        gate.searchEnded(false, replaced -> order.add("again"));
        assertEquals(3, order.size());
    }

    @Test public void aSearchThatHasHeardFromEverySourceIsLeftAlone() {
        SearchSourceGate gate = gate(() -> List.of(new Site()));
        List<List<Site>> searches = new ArrayList<>();
        ended(gate);
        gate.search(searches::add);
        ended(gate);
        assertEquals(1, searches.size());
        assertTrue(told.isEmpty());
    }

    /** A phone put another configuration in place once the search was over: pressed, its cards said 暂时无法连接此资源. */
    @Test public void aFinishedSearchIsBegunAgainInAnotherConfiguration() {
        SearchSourceGate gate = gate(() -> List.of(new Site()));
        List<List<Site>> searches = new ArrayList<>();
        gate.search(searches::add);
        finished(gate);
        assertEquals(1, searches.size());
        revision++;
        address = "二";
        finished(gate);
        assertEquals("the cards go", List.of("replaced"), told);
        assertEquals(2, searches.size());
        finished(gate);
        assertEquals("once", 2, searches.size());
    }

    /** Loaded anew, or back after a switch that failed, it still has the sources the cards are from. */
    @Test public void aFinishedSearchIsLeftAloneByTheSameConfiguration() {
        SearchSourceGate gate = gate(() -> List.of(new Site()));
        List<List<Site>> searches = new ArrayList<>();
        gate.search(searches::add);
        finished(gate);
        revision += 3;
        finished(gate);
        assertEquals(1, searches.size());
        assertTrue(told.isEmpty());
        revision++;
        address = "二";
        finished(gate);
        assertEquals("another one after that", 2, searches.size());
        assertEquals(List.of("replaced"), told);
    }

    /** Another load took the place of the one waited for: its sources are asked once they are there. */
    @Test public void aSearchCutShortWaitsForSourcesNotThereYet() {
        AtomicReference<List<Site>> config = new AtomicReference<>(List.of(new Site()));
        SearchSourceGate gate = gate(config::get);
        List<List<Site>> searches = new ArrayList<>();
        gate.search(searches::add);
        revision++;
        address = "二";
        config.set(List.of());
        ended(gate);
        assertTrue(gate.isWaitingForConfig());
        assertEquals(List.of(), searches.get(1));
        config.set(List.of(new Site(), new Site()));
        gate.configReady();
        assertFalse(gate.isWaitingForConfig());
        assertEquals(2, searches.get(2).size());
        ended(gate);
        assertEquals("asked in the configuration there now", 3, searches.size());
    }

    /** Opened before the configuration was there: its load is no reason to search twice. */
    @Test public void aSearchThatWaitedForItsSourcesIsNotBegunAgainWhenItEnds() {
        AtomicReference<List<Site>> config = new AtomicReference<>(List.of());
        SearchSourceGate gate = gate(config::get);
        List<List<Site>> searches = new ArrayList<>();
        gate.search(searches::add);
        revision += 2;
        config.set(List.of(new Site()));
        gate.configReady();
        ended(gate);
        assertEquals(2, searches.size());
        assertTrue(told.isEmpty());
    }

    @Test public void aPageLeftIsNotSearchedAgain() {
        SearchSourceGate gate = gate(() -> List.of(new Site()));
        List<List<Site>> searches = new ArrayList<>();
        gate.search(searches::add);
        gate.cancel();
        revision++;
        ended(gate);
        assertEquals(1, searches.size());
        assertTrue(told.isEmpty());
    }
}
