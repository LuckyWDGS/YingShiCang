package com.fongmi.android.tv.api.loader;

import com.fongmi.android.tv.diagnostics.CrashTrail;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * What the log says of a plugin package (issue #103: a configuration whose plugin keeps ending the app): which file it
 * is, by its content, and how it is packed. Never its address nor anything the configuration calls it, so that the
 * same package is recognised on two devices and compared with a public one.
 */
final class PluginPackage {

    // The stub's native library, one for each ABI: assets/ftyguard_v7.so.
    private static final Pattern SHELL = Pattern.compile("assets/([a-z]{2,8})guard_v[78]\\.so");

    /**
     * What the stub's Init.loader() answers after its start-up. {@code state}: ok, null (it has no loader of unpacked
     * classes), or none (the package has no such method, as every package that is not packed).
     */
    record Inner(String state, Object loader) {
    }

    private static final Inner NONE = new Inner("none", null);

    private PluginPackage() {
    }

    /** The file's short name: the start of its SHA-256, "" when it could not be read. */
    static String fingerprint(String sha256) {
        return sha256 == null || sha256.length() < CrashTrail.FINGERPRINT ? "" : sha256.substring(0, CrashTrail.FINGERPRINT);
    }

    /** The kind of packing, from the name of the stub's native library: fty, wex …; other when it has none known here. */
    static String shell(File file) {
        try (ZipFile zip = new ZipFile(file)) {
            for (var entries = zip.entries(); entries.hasMoreElements(); ) {
                ZipEntry entry = entries.nextElement();
                Matcher matcher = SHELL.matcher(entry.getName());
                if (matcher.matches()) return matcher.group(1);
            }
        } catch (IOException | RuntimeException unreadable) {
            // Said as a package of another kind.
        }
        return "other";
    }

    /**
     * Asked once for each package loaded, after its Init.init: this runs the plugin's code. In the packages looked
     * into, loader() only reads what init stored, and each source class hands it to the native library that makes the
     * class (DexNative.getSpider) without looking whether it is null.
     */
    static Inner inner(ClassLoader outer, Class<?> type) {
        try {
            Class<?> init = Class.forName("com.github.catvod.spider.Init", false, outer);
            Method method = init.getDeclaredMethod("loader");
            if (init.getClassLoader() != outer || method.getReturnType() != type || method.getModifiers() != (Modifier.PUBLIC | Modifier.STATIC)) return NONE;
            method.setAccessible(true);
            Object loader = method.invoke(null);
            return new Inner(loader == null ? "null" : "ok", loader);
        } catch (Throwable unlike) {
            return NONE;
        }
    }

    /** main: the configuration's own package, not one that a source names for itself. open, init: ms the system took to open it, and its entry to return. */
    static String line(String fingerprint, long bytes, String shell, Inner inner, boolean main, long open, long init) {
        return "sha=" + (fingerprint.isEmpty() ? "?" : fingerprint) + " kb=" + bytes / 1024 + " shell=" + shell
                + " loader=" + inner.state() + " main=" + (main ? "yes" : "no") + " ms=" + (open + init) + " open=" + open + " init=" + init;
    }
}
