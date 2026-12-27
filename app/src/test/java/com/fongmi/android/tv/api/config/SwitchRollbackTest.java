package com.fongmi.android.tv.api.config;

import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.impl.Callback;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** What a switch's answer does, by whether its load is still the last one of the configuration in use. */
public class SwitchRollbackTest {

    private final List<String> told = new ArrayList<>();
    private VodConfig before;
    private VodConfig next;
    private Callback answer;

    private static Config config(int id, String url) {
        Config config = Config.create(0).url(url);
        config.setId(id);
        return config;
    }

    @Before
    public void setUp() {
        before = VodConfig.get();
        VodConfig.switchWithRollback(config(1, "http://qa/1"), false, new Callback());
        next = VodConfig.get();
        answer = VodConfig.rollback(before, next, new Callback() {
            @Override public void success() { told.add("success"); }
            @Override public void error(String message) { told.add(message); }
        });
        answer.start();
    }

    @After
    public void tearDown() {
        VodConfig.get().config(null);
    }

    @Test
    public void aFailurePutsTheOneBeforeBack() {
        answer.error("没有连上");
        assertSame(before, VodConfig.get());
        assertEquals(List.of("加载失败：没有连上"), told);
    }

    /** Called off without another load in its place: it used to go without a word, and the page waited for ever. */
    @Test
    public void aLoadThatWasCalledOffIsAFailureToo() {
        answer.error();
        assertSame(before, VodConfig.get());
        assertEquals(List.of("加载失败"), told);
    }

    /** Its failure was on its way when the other load took its place: rolling back would take the instance from under it. */
    @Test
    public void theAnswerOfAReplacedLoadIsDropped() {
        next.load(new Callback());
        answer.error("没有连上");
        answer.success();
        assertSame(next, VodConfig.get());
        assertEquals(List.of(), told);
    }

    /** The start-up load of the one before ends after the switch: it is not the newest configuration any more. */
    @Test
    public void aLoadThatEndsLateIsNotStoredAsTheNewest() {
        Config one = config(2, "http://qa/2");
        assertFalse(before.isCurrent());
        assertFalse(BaseConfig.stored(one, one, before.isCurrent()));
        assertTrue(BaseConfig.stored(one, one, next.isCurrent()));
    }

    /** It ended during the switch and is in use again after all: the live side it left alone is its own once more. */
    @Test
    public void whatALateLoadLeftOutIsDoneWhenItIsInUseAgain() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        before.untold.set(done::countDown);
        answer.error("没有连上");
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertNull(before.untold.get());
    }

    /** An address edited into a catalog that leads back to the old address: one id, and the catalog's own is no line. */
    @Test
    public void aCatalogIsNotStoredOverTheLineItLedTo() {
        assertFalse(BaseConfig.stored(config(1, "http://qa/catalog"), config(1, "http://qa/1"), true));
        assertFalse(BaseConfig.stored(config(1, "http://qa/1"), config(2, "http://qa/1"), true));
        assertFalse(BaseConfig.stored(config(1, "http://qa/1"), null, true));
    }
}
