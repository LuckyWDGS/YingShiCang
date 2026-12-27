package com.fongmi.android.tv.api;

import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import org.junit.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.Assert.*;

public class SearchPosterEnrichmentTest {
    private static Vod hit(String id, String name, String pic) {
        return new Vod() {
            private String shown = pic;
            @Override public String getId() { return id; }
            @Override public String getName() { return name; }
            @Override public String getPic() { return shown; }
            @Override public void setPic(String value) { shown = value; }
        };
    }
    private static Result result(Vod... items) { Result result = new Result(); result.setList(List.of(items)); return result; }

    @Test public void optionalPosterFailurePreservesAlreadyValidHits() {
        Vod hit = hit("real-id", "real-name", "");
        Result initial = result(hit);
        assertSame(initial, SearchPosterEnrichment.apply(initial, () -> { throw new IOException("Poster timeout"); }));
        assertEquals(1, initial.getList().size());
        assertSame(hit, initial.getList().get(0));
    }

    @Test public void onlyThePosterIsTakenOverAndOnlyWhereThereWasNone() {
        Vod a = hit("a", "现在就出发4", ""), b = hit("b", "B", ""), c = hit("c", "C", "own");
        Result initial = result(a, b, c);
        SearchPosterEnrichment.apply(initial, () -> result(hit("a", "现在就出发 第四季 2026", "poster"), hit("c", "C", "other"), hit("extra", "Other", "poster")));
        assertEquals(3, initial.getList().size());
        assertSame(a, initial.getList().get(0));
        assertEquals("现在就出发4", a.getName());
        assertEquals("poster", a.getPic());
        assertSame(b, initial.getList().get(1));
        assertEquals("", b.getPic());
        assertEquals("own", c.getPic());
    }

    @Test public void emptyOrInvalidPosterRowsCannotEraseValidSearchResults() {
        Vod hit = hit("a", "A", "");
        Result initial = result(hit);
        SearchPosterEnrichment.apply(initial, () -> result(hit("a", "", "poster")));
        assertSame(hit, initial.getList().get(0));
        SearchPosterEnrichment.apply(initial, () -> result());
        assertSame(hit, initial.getList().get(0));
    }
}
