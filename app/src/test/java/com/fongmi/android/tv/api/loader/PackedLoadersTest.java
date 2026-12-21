package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PackedLoadersTest {

    @Test
    public void nothingIsReusedBeforeAPackedPackageWasLoaded() {
        PackedLoaders<Object> packed = new PackedLoaders<>();
        assertTrue(packed.isEmpty());
        assertNull(packed.find("/jar/a.jar", "h1"));
    }

    @Test
    public void theSameContentGetsTheSameLoaderWhereverItLies() {
        PackedLoaders<Object> packed = new PackedLoaders<>();
        Object loader = new Object();
        packed.add("/jar/a.jar", "h1", loader);
        assertFalse(packed.isEmpty());
        PackedLoaders.Reuse<Object> again = packed.find("/jar/a.jar", "h1");
        assertSame(loader, again.loader);
        assertTrue(again.same);
        assertEquals("h1", again.hash);
        // Another address whose package has the same content.
        assertSame(loader, packed.find("/jar/b.jar", "h1").loader);
        // Another package elsewhere: loaded as before.
        assertNull(packed.find("/jar/c.jar", "h2"));
    }

    @Test
    public void aChangedFileKeepsThePackageThisProcessLoaded() {
        PackedLoaders<Object> packed = new PackedLoaders<>();
        Object loader = new Object();
        packed.add("/jar/a.jar", "h1", loader);
        PackedLoaders.Reuse<Object> kept = packed.find("/jar/a.jar", "h2");
        assertSame(loader, kept.loader);
        assertFalse(kept.same);
        // Told against the content in use, not the new file's.
        assertEquals("h1", kept.hash);
        // Unreadable file (no hash): the loader at that place.
        assertSame(loader, packed.find("/jar/a.jar", null).loader);
        assertNull(packed.find("/jar/c.jar", null));
    }

    @Test
    public void theFirstLoaderOfAContentOrPlaceStays() {
        PackedLoaders<Object> packed = new PackedLoaders<>();
        Object first = new Object(), second = new Object();
        packed.add("/jar/a.jar", "h1", first);
        packed.add("/jar/a.jar", "h2", second);
        packed.add("/jar/b.jar", "h1", second);
        assertSame(first, packed.find("/jar/a.jar", "h1").loader);
        assertSame(first, packed.find("/jar/a.jar", "h3").loader);
        packed.add("/jar/c.jar", null, second);
        assertNull(packed.find("/jar/c.jar", "h4"));
    }
}
