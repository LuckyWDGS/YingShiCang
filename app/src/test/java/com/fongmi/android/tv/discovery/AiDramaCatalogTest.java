package com.fongmi.android.tv.discovery;

import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class AiDramaCatalogTest {
    @Test public void finerComicTopicsCombineWithLatestAndCannotLeakIntoAiType() {
        var sort = new AiDramaCatalog.Group("sort", "排序", "", List.of(option("默认", ""), option("最新", "online_time")));
        var comic = new AiDramaCatalog.Category("comic", "AI漫剧", List.of(
                topic("", option("全部", ""), option("玄幻", "fantasy"), option("求生", "native:379")), sort));
        var ai = new AiDramaCatalog.Category("ai", "AI短剧", List.of(
                topic("", option("全部", ""), option("玄幻", "fantasy")), sort));
        var catalog = new AiDramaCatalog(List.of(comic, ai));
        var state = new AiDramaCatalog.State(catalog, "source");
        assertTrue(state.select("sort", "online_time"));
        assertTrue(state.select("topic", "native:379"));
        assertEquals("online_time", state.value("sort"));
        var restored = new AiDramaCatalog.State(catalog, "source"); restored.restore(state.serialize());
        assertEquals("native:379", restored.value("topic"));
        assertEquals("online_time", restored.value("sort"));
        assertTrue(restored.select(AiDramaCatalog.CATEGORY, "ai"));
        assertEquals("", restored.value("topic"));
        // Same option on the new type: the sort choice carries over, the comic-only topic does not.
        assertEquals("online_time", restored.value("sort"));
        assertFalse(restored.select("topic", "native:379"));
        var changed = new AiDramaCatalog.State(new AiDramaCatalog(List.of(
                new AiDramaCatalog.Category("comic", "AI漫剧", ai.groups))), "source");
        changed.restore(state.serialize());
        assertEquals("", changed.value("topic"));
    }
    private static AiDramaCatalog.Group topic(String initial, AiDramaCatalog.Option... options) {
        return new AiDramaCatalog.Group("topic", "题材", initial, List.of(options));
    }
    private static AiDramaCatalog.Option option(String label, String value) { return new AiDramaCatalog.Option(label, value); }
    private static AiDramaCatalog catalog() {
        var topic = topic("", option("全部", ""), option("爱情", "romance"), option("玄幻", "fantasy"));
        return new AiDramaCatalog(List.of(new AiDramaCatalog.Category("comic", "AI漫剧", List.of(topic)),
                new AiDramaCatalog.Category("ai", "AI短剧", List.of(topic))));
    }

    private static AiDramaCatalog sortableCatalog() {
        var topic = topic("", option("全部", ""), option("爱情", "romance"));
        var sort = new AiDramaCatalog.Group(AiDramaCatalog.SORT, "排序", "",
                List.of(option("默认", ""), option("最新", AiDramaCatalog.LATEST)));
        return new AiDramaCatalog(List.of(new AiDramaCatalog.Category("comic", "AI漫剧", List.of(topic, sort)),
                new AiDramaCatalog.Category("ai", "AI短剧", List.of(topic, sort))));
    }

    @Test public void typeOnlyKeepsTheTypeAndRestoresTopicAndSortDefaults() {
        var sort = new AiDramaCatalog.Group("sort", "排序", "", List.of(option("默认", ""), option("最新", "online_time")));
        var comic = new AiDramaCatalog.Category("comic", "AI漫剧", List.of(topic("", option("全部", ""), option("求生", "native:379")), sort));
        var ai = new AiDramaCatalog.Category("ai", "AI短剧", List.of(topic("", option("全部", ""), option("玄幻", "fantasy")), sort));
        var catalog = new AiDramaCatalog(List.of(comic, ai));
        var state = new AiDramaCatalog.State(catalog, "source");
        assertTrue(state.select(AiDramaCatalog.CATEGORY, "ai"));
        assertTrue(state.select("topic", "fantasy"));
        var restored = new AiDramaCatalog.State(catalog, "source");
        restored.restore(AiDramaCatalog.typeOnly(state.serialize()));
        assertEquals("ai", restored.categoryId());
        assertEquals("", restored.value("topic"));
        assertEquals("", restored.value("sort"));
        assertEquals("", AiDramaCatalog.typeOnly("not json"));
        assertEquals("", AiDramaCatalog.typeOnly(null));
    }

    @Test public void latestAndTopicAreIndependentAndPersistOnlyLegalValues() {
        var state = new AiDramaCatalog.State(sortableCatalog(), "scope");
        assertTrue(state.select("topic", "romance"));
        assertTrue(state.select(AiDramaCatalog.SORT, AiDramaCatalog.LATEST));
        assertEquals("romance", state.value("topic"));
        assertEquals(AiDramaCatalog.LATEST, state.value(AiDramaCatalog.SORT));
        assertTrue(state.select("topic", ""));
        assertEquals(AiDramaCatalog.LATEST, state.value(AiDramaCatalog.SORT));
        assertTrue(state.select("topic", "romance"));
        assertTrue(state.select(AiDramaCatalog.SORT, ""));
        assertEquals("romance", state.value("topic"));
        assertFalse(state.select(AiDramaCatalog.SORT, "unverified"));
        assertTrue(state.select(AiDramaCatalog.SORT, AiDramaCatalog.LATEST));
        var restored = new AiDramaCatalog.State(sortableCatalog(), "scope");
        restored.restore(state.serialize());
        assertEquals("romance", restored.value("topic"));
        assertEquals(AiDramaCatalog.LATEST, restored.value(AiDramaCatalog.SORT));
    }

    @Test public void nativeTypeAndTopicAreIndependentFromMovieTvGroupsAndPreserveRequestValues() {
        var catalog = catalog(); var state = new AiDramaCatalog.State(catalog, "source-scope");
        assertEquals(List.of("类型", "题材"), state.groups().stream().map(group -> group.label).toList());
        assertEquals(List.of("AI漫剧", "AI短剧"), state.groups().get(0).options.stream().map(option -> option.label).toList());
        assertEquals("comic", state.categoryId()); assertEquals(Map.of("topic", ""), state.extend());
        assertTrue(state.select("topic", "romance")); assertEquals(Map.of("topic", "romance"), state.extend());
        assertFalse(state.extend().containsKey(AiDramaCatalog.CATEGORY));
        assertFalse(state.select("sort", "popular")); assertFalse(state.select("topic", "爱情"));
        assertFalse(state.select("genre", "喜剧"));
    }

    @Test public void validNativeDefaultsAndExactWhitespaceValuesAreRetained() {
        var topic = topic(" native ", option("默认", " native "), option("其他", "other"));
        var state = new AiDramaCatalog.State(new AiDramaCatalog(List.of(new AiDramaCatalog.Category(" comic ", "AI漫剧", List.of(topic)))), "scope");
        assertEquals(" comic ", state.categoryId()); assertEquals(" native ", state.extend().get("topic"));
        assertFalse(state.select("topic", "native"));
    }

    @Test public void changingTypeKeepsOnlySemanticallyMatchingDeclaredFacetChoices() {
        var first = new AiDramaCatalog.Category("comic", "AI漫剧", List.of(topic("", option("全部", ""), option("爱情", "romance")),
                new AiDramaCatalog.Group("quality", "品质", "all", List.of(option("全部", "all"), option("高清", "hd")))));
        var second = new AiDramaCatalog.Category("ai", "AI短剧", List.of(topic("", option("全部", ""), option("爱情", "romance"))));
        var third = new AiDramaCatalog.Category("changed", "其他", List.of(topic("", option("全部", ""), option("名称已变", "romance"))));
        var state = new AiDramaCatalog.State(new AiDramaCatalog(List.of(first, second, third)), "scope");
        state.select("topic", "romance"); state.select("quality", "hd");
        assertTrue(state.select(AiDramaCatalog.CATEGORY, "ai"));
        assertEquals(Map.of("topic", "romance"), state.extend());
        assertTrue(state.select(AiDramaCatalog.CATEGORY, "changed")); assertEquals(Map.of("topic", ""), state.extend());
        assertFalse(state.select(AiDramaCatalog.CATEGORY, "made-up"));
    }

    @Test public void restorationRequiresExactSourceScopeAndCurrentMetadataChoices() {
        var source = new AiDramaCatalog.State(catalog(), "scope1");
        source.select(AiDramaCatalog.CATEGORY, "ai"); source.select("topic", "romance");
        String saved = source.serialize();
        var restored = new AiDramaCatalog.State(catalog(), "scope1"); restored.restore(saved);
        assertEquals("ai", restored.categoryId()); assertEquals("romance", restored.value("topic"));
        var replaced = new AiDramaCatalog.State(catalog(), "scope2"); replaced.restore(saved);
        assertEquals("comic", replaced.categoryId()); assertEquals("", replaced.value("topic"));
        var damaged = new AiDramaCatalog.State(catalog(), "scope1");
        damaged.restore("{\"scope\":\"scope1\",\"category\":\"ai\",\"extend\":{\"topic\":\"removed\",\"sort\":\"hot\"}}");
        assertEquals("ai", damaged.categoryId()); assertEquals(Map.of("topic", ""), damaged.extend());
        assertFalse(JsonParser.parseString(damaged.serialize()).getAsJsonObject().toString().contains("sort"));
    }

    @Test public void invalidOrNonStringSavedChoicesCannotForgeNativeFilters() {
        for (String json : List.of("not json", "[]", "{\"scope\":\"scope1\",\"category\":12}",
                "{\"scope\":\"scope1\",\"category\":\"ai\",\"extend\":{\"topic\":123}}")) {
            var state = new AiDramaCatalog.State(catalog(), "scope1"); state.restore(json);
            assertEquals("", state.value("topic")); assertEquals(1, state.extend().size());
        }
    }

    @Test public void snapshotsAndCatalogListsCannotBeMutatedByPendingRequests() {
        var options = new ArrayList<>(List.of(option("全部", ""), option("爱情", "romance")));
        var group = new AiDramaCatalog.Group("topic", "题材", "", options); options.clear();
        assertEquals(2, group.options.size());
        var state = new AiDramaCatalog.State(catalog(), "scope"); var pending = state.snapshot();
        state.select("topic", "romance"); assertEquals("", pending.value("topic"));
        try { pending.extend().put("topic", "forged"); fail(); } catch (UnsupportedOperationException expected) { }
        try { group.options.clear(); fail(); } catch (UnsupportedOperationException expected) { }
    }

    @Test public void duplicateAndUnsupportedMetadataDoesNotCreatePhantomOptions() {
        var empty = new AiDramaCatalog.Group("empty", "无选项", "", List.of());
        var topic = topic("missing", option("全部", ""), option("重复", ""), option("爱情", "romance"));
        var catalog = new AiDramaCatalog(List.of(new AiDramaCatalog.Category("", "无ID", List.of(topic)),
                new AiDramaCatalog.Category("comic", "AI漫剧", List.of(empty, topic)),
                new AiDramaCatalog.Category("comic", "重复类别", List.of())));
        var state = new AiDramaCatalog.State(catalog, "scope");
        assertEquals(1, catalog.categories().size()); assertEquals(2, state.groups().size());
        assertEquals("", state.value("topic")); assertEquals(2, state.groups().get(1).options.size());
        assertTrue(new AiDramaCatalog(List.of()).groups(state).isEmpty());
    }

    private static AiDramaCatalog.State saved(AiDramaCatalog catalog, String topic) {
        var state = new AiDramaCatalog.State(catalog, "source"); state.select("topic", topic); return state;
    }

    @Test public void aTopicUnderAnotherNumberIsFoundByItsName() {
        String saved = saved(new AiDramaCatalog(List.of(new AiDramaCatalog.Category("comic", "AI漫剧", List.of(
                topic("", option("全部", ""), option("求生", "native:379")))))), "native:379").serialize();
        var renumbered = new AiDramaCatalog(List.of(new AiDramaCatalog.Category("7", "AI短剧", List.of(topic("", option("全部", "")))),
                new AiDramaCatalog.Category("8", "AI漫剧", List.of(topic("", option("全部", ""), option("都市", "native:379"), option("求生", "native:12"))))));
        var restored = new AiDramaCatalog.State(renumbered, "source"); restored.restore(saved);
        assertEquals("8", restored.categoryId());
        assertEquals("native:12", restored.value("topic"));
        assertEquals("求生", restored.labels());
        assertTrue(restored.missing().isEmpty());
    }

    @Test public void aTopicThatIsGoneIsNamedAndTheNameOutlastsACopy() {
        String saved = saved(catalog(), "romance").serialize();
        var without = new AiDramaCatalog(List.of(new AiDramaCatalog.Category("comic", "AI漫剧", List.of(topic("", option("全部", ""))))));
        var restored = new AiDramaCatalog.State(without, "source"); restored.restore(saved);
        assertEquals("", restored.value("topic"));
        assertEquals(List.of("爱情"), restored.snapshot().missing());
        assertEquals("爱情", restored.snapshot().missingLabels());
        assertFalse(restored.narrowed());
        assertFalse(AiDramaRunner.selectionRestorable(new AiDramaCatalog(without.categories(), false), "source", saved));
    }

    @Test public void whatIsGoneFromARecordWithoutNamesIsNotCalledByItsId() {
        for (String saved : List.of("{\"scope\":\"source\",\"category\":\"comic\",\"extend\":{\"topic\":\"native:379\",\"sort\":\"hot\"}}",
                "{\"scope\":\"source\",\"category\":\"gone\",\"extend\":{\"topic\":\"romance\"}}")) {
            var state = new AiDramaCatalog.State(catalog(), "source"); state.restore(saved);
            assertFalse(saved, state.missing().isEmpty());
            assertEquals(saved, "", state.missingLabels());
            assertEquals(saved, "", AiDramaCatalog.labels(saved));
        }
    }

    @Test public void aNativeDefaultIsNoChoice() {
        var topic = topic("all", option("全部", "all"), option("爱情", "romance"));
        var state = new AiDramaCatalog.State(new AiDramaCatalog(List.of(new AiDramaCatalog.Category("comic", "AI漫剧", List.of(topic)))), "source");
        assertFalse(state.narrowed());
        assertEquals("", state.labels());
        assertFalse(AiDramaCatalog.narrows(state.serialize()));
        state.select("topic", "romance");
        assertTrue(state.narrowed());
        assertTrue(AiDramaCatalog.narrows(state.serialize()));
        assertEquals("爱情", AiDramaCatalog.labels(state.serialize()));
        assertFalse(AiDramaCatalog.narrows(AiDramaCatalog.typeOnly(state.serialize())));
    }

    @Test public void theSortAloneLeavesNothingOut() {
        var state = new AiDramaCatalog.State(sortableCatalog(), "source");
        state.select(AiDramaCatalog.SORT, AiDramaCatalog.LATEST);
        assertFalse(state.narrowed());
        assertFalse(AiDramaCatalog.narrows(state.serialize()));
    }

    @Test public void whatWasKeptUnderTheOldScopeMovesToTheNewOneOnlyForTheSameSource() {
        String old = "{\"scope\":\"build-1\",\"category\":\"comic\",\"extend\":{\"topic\":\"romance\"}}";
        assertTrue(AiDramaCatalog.narrows(old));
        String moved = AiDramaCatalog.rescoped(old, "build-1", "source");
        assertTrue(AiDramaCatalog.from(moved, "source"));
        var state = new AiDramaCatalog.State(catalog(), "source"); state.restore(moved);
        assertEquals("romance", state.value("topic"));
        assertEquals("", AiDramaCatalog.rescoped(old, "build-2", "source"));
        assertEquals("", AiDramaCatalog.rescoped(moved, "build-1", "source"));
        assertEquals("", AiDramaCatalog.rescoped("broken", "build-1", "source"));
        assertFalse(AiDramaCatalog.from("", "source"));
        assertFalse(AiDramaCatalog.from(old, "source"));
    }

    @Test public void theSourceIsTheSameBehindItsGuard() {
        assertEquals(AiDramaRunner.owner("ai", "csp_AiDj"), AiDramaRunner.owner("ai", "csp_AiDjGuard"));
        assertNotEquals(AiDramaRunner.owner("ai", "csp_AiDj"), AiDramaRunner.owner("other", "csp_AiDj"));
        assertEquals("", AiDramaRunner.owner(null));
    }
}
