package com.fongmi.android.tv.api.loader;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipFile;

/**
 * A failed refresh must never truncate the previously initialized plugin. An online download wins, then the
 * copy an online load verified within the last day. The app carries no plugin package of its own: the one
 * it shipped until 3.6.10 (the provider's build of 2026-10-22) was bound to that build's address and
 * checksum, the provider changes the address with every build, and so it had not been reachable since.
 */
public final class JarArtifact {
    public interface Fetcher { void fetch(File destination) throws IOException; }
    /** sha256: of the file as it is loaded, null when it could not be read. */
    public interface Loader { void load(File file, String sha256); }
    private static final long TTL_MS = 24 * 60 * 60 * 1000L;

    private JarArtifact() {}

    public static void load(File target, String identity, String expectedMd5, long now, Fetcher fetcher, Loader loader) throws IOException {
        checkCanceled();
        File marker = new File(target + ".verified");
        if (!expectedMd5.isEmpty() && target.isFile() && expectedMd5.equalsIgnoreCase(hash(target, "MD5"))) {
            String sha = sha256(target);
            loader.load(target, sha);
            mark(marker, sha, identity, now);
            return;
        }
        IOException failure = null;
        File staged = File.createTempFile("plugin-", ".jar", target.getParentFile());
        try {
            boolean downloaded = false;
            for (int attempt = 0; attempt < 2; attempt++) {
                checkCanceled();
                try {
                    fetcher.fetch(staged);
                    checkCanceled();
                    validate(staged, expectedMd5);
                    downloaded = true;
                    break;
                } catch (IOException e) {
                    checkCanceled();
                    if ("Canceled".equals(e.getMessage())) throw e;
                    failure = e;
                }
            }
            if (!downloaded) {
                String sha = cachedHash(target, identity, now);
                if (sha != null && (expectedMd5.isEmpty() || expectedMd5.equalsIgnoreCase(hash(target, "MD5")))) {
                    loader.load(target, sha);
                    return; // A fallback never renews its own age.
                }
                throw failure;
            }
            File backup = File.createTempFile("plugin-previous-", ".jar", target.getParentFile());
            boolean previous = target.isFile();
            if (previous) Files.copy(target.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            try {
                checkCanceled();
                Files.move(staged.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                String sha = sha256(target);
                loader.load(target, sha);
                mark(marker, sha, identity, now);
            } catch (RuntimeException | Error | IOException e) {
                if (previous) Files.move(backup.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                else Files.deleteIfExists(target.toPath());
                throw e;
            } finally {
                Files.deleteIfExists(backup.toPath());
            }
        } finally {
            Files.deleteIfExists(staged.toPath());
        }
    }

    /**
     * The SHA-256 of the copy an online load verified for this identity within the last day, when the file
     * is still that copy; null otherwise. Nothing is fetched: a start from the saved configuration loads
     * this copy first and refreshes it afterwards.
     */
    public static String cachedHash(File target, String identity, long now) {
        if (!target.isFile()) return null;
        try {
            String[] record = Files.readString(new File(target + ".verified").toPath()).split("\n", 3);
            long age = now - Long.parseLong(record[0]);
            return age >= 0 && age < TTL_MS && identity.equals(record[2]) && record[1].equals(hash(target, "SHA-256")) ? record[1] : null;
        } catch (CancellationException e) { throw e; }
        catch (IOException | RuntimeException e) { return null; }
    }

    private static void validate(File file, String md5) throws IOException {
        boolean dex;
        try (var input = Files.newInputStream(file.toPath())) {
            byte[] header = new byte[8];
            dex = input.read(header) == 8 && header[0] == 'd' && header[1] == 'e' && header[2] == 'x'
                    && header[3] == '\n' && header[7] == 0;
        }
        if (!dex) {
            try (ZipFile zip = new ZipFile(file)) {
                if (zip.getEntry("classes.dex") == null) throw new IOException("源插件缺少 classes.dex");
            }
        }
        if (!md5.isEmpty() && !md5.equalsIgnoreCase(hash(file, "MD5"))) throw new IOException("源插件校验失败");
    }

    static String hash(File file, String algorithm) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            try (var input = Files.newInputStream(file.toPath())) {
                byte[] bytes = new byte[16 * 1024];
                int count;
                while ((count = input.read(bytes)) != -1) { checkCanceled(); digest.update(bytes, 0, count); }
            }
            StringBuilder result = new StringBuilder();
            for (byte b : digest.digest()) result.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    /** Read once for a load: the loader and the marker are both told. */
    private static String sha256(File file) {
        try { return hash(file, "SHA-256"); }
        catch (IOException e) { return null; }
    }

    private static void mark(File marker, String sha, String identity, long now) {
        try {
            if (sha == null) throw new IOException("unreadable");
            Files.writeString(marker.toPath(), now + "\n" + sha + "\n" + identity);
        } catch (IOException ignored) { marker.delete(); } // Cache bookkeeping cannot invalidate a loaded plugin.
    }

    private static void checkCanceled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }
}
