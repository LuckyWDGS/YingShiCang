package com.fongmi.android.tv.source;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.impl.Callback;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** One switch of the configuration at a time; a load never answers on the JVM, as one that hangs. */
public class SourceManagerTest {

    private final List<String> told = new ArrayList<>();

    private static Config config(int id) {
        Config config = Config.create(0).url("http://qa/" + id);
        config.setId(id);
        return config;
    }

    private Callback answers(String name) {
        return new Callback() {
            @Override public void start() { told.add(name + " start"); }
            @Override public void success() { told.add(name + " success"); }
            @Override public void error(String message) { told.add(name + " error"); }
        };
    }

    @After
    public void tearDown() {
        VodConfig.get().config(config(9)).load(new Callback());
        VodConfig.get().config(null);
    }

    @Test
    public void aSecondSwitchIsRefusedWhileTheFirstLoads() {
        SourceManager.activate(config(1), answers("first"));
        assertTrue(SourceManager.busy());
        SourceManager.activate(config(2), answers("second"));
        assertEquals(List.of("first start", "second error"), told);
        assertEquals(1, VodConfig.getCid());
    }

    /** A cast, a phone's history or Home opened again loads on the same instance, and the switch gets no answer. */
    @Test
    public void aSwitchAnotherLoadHasReplacedHoldsNobodyUp() {
        SourceManager.activate(config(1), answers("first"));
        VodConfig.get().config(config(3)).load(new Callback());
        assertFalse(SourceManager.busy());
        SourceManager.activate(config(2), answers("second"));
        assertEquals(List.of("first start", "second start"), told);
        assertEquals(2, VodConfig.getCid());
        assertTrue("the second one's own", SourceManager.busy());
    }

    @Test
    public void aSwitchThatDoesNotStartHoldsNobodyUpAndLeavesTheOneInUse() {
        VodConfig inUse = VodConfig.get();
        assertThrows(IllegalStateException.class, () -> SourceManager.activate(config(1), new Callback() {
            @Override public void start() { throw new IllegalStateException("the page is gone"); }
        }));
        assertFalse(SourceManager.busy());
        assertSame(inUse, VodConfig.get());
        SourceManager.activate(config(2), answers("second"));
        assertEquals(List.of("second start"), told);
        assertNotSame(inUse, VodConfig.get());
    }
}
