package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import com.github.catvod.spider.Init;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class PluginPackageTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File zip(String... names) throws Exception {
        File file = folder.newFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) {
            for (String name : names) out.putNextEntry(new ZipEntry(name));
        }
        return file;
    }

    @Test
    public void aFileIsNamedByTheStartOfItsContentsHash() {
        assertEquals("1a2b3c4d5e6f", PluginPackage.fingerprint("1a2b3c4d5e6f7890aaaa"));
        assertEquals("", PluginPackage.fingerprint(null));
        assertEquals("", PluginPackage.fingerprint(""));
    }

    @Test
    public void theKindOfPackingIsReadFromTheStubsLibrary() throws Exception {
        assertEquals("fty", PluginPackage.shell(zip("classes.dex", "assets/ftyshinidie.guard", "assets/ftyguard_v7.so", "assets/ftyguard_v8.so")));
        assertEquals("wex", PluginPackage.shell(zip("classes.dex", "assets/wexguard_v8.so")));
        // Nothing else of the package gets into the log.
        assertEquals("other", PluginPackage.shell(zip("classes.dex", "assets/example.comguard_v7.so", "lib/ftyguard_v7.so")));
        File bare = folder.newFile();
        Files.write(bare.toPath(), new byte[]{'d', 'e', 'x', '\n'});
        assertEquals("other", PluginPackage.shell(bare));
    }

    @Test
    public void theLineHoldsNoAddressAndNoName() {
        PluginPackage.Inner none = new PluginPackage.Inner("none", null);
        assertEquals("sha=1a2b3c4d5e6f kb=1415 shell=fty loader=null main=yes ms=83 open=31 init=52",
                PluginPackage.line("1a2b3c4d5e6f", 1_449_796, "fty", new PluginPackage.Inner("null", null), true, 31, 52));
        assertEquals("sha=? kb=0 shell=none loader=none main=no ms=5 open=5 init=0", PluginPackage.line("", 12, "none", none, false, 5, 0));
    }

    @Test
    public void aStubWithoutItsInnerLoaderIsToldFromAPackageThatHasNone() {
        ClassLoader outer = Init.class.getClassLoader();
        Init.answer = null;
        PluginPackage.Inner inner = PluginPackage.inner(outer, Object.class);
        assertEquals("null", inner.state());
        assertNull(inner.loader());
        Object unpacked = Init.answer = new Object();
        inner = PluginPackage.inner(outer, Object.class);
        assertEquals("ok", inner.state());
        assertSame(unpacked, inner.loader());
        // Another method than the one looked into, one that throws, and no Init at all.
        assertEquals("none", PluginPackage.inner(outer, ClassLoader.class).state());
        Init.answer = new IllegalStateException();
        assertEquals("none", PluginPackage.inner(outer, Object.class).state());
        assertEquals("none", PluginPackage.inner(new ClassLoader(null) { }, Object.class).state());
        // An Init found in a parent is not this package's.
        Init.answer = unpacked;
        assertEquals("none", PluginPackage.inner(new ClassLoader(outer) { }, Object.class).state());
    }
}
