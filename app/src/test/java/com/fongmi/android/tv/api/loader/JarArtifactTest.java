package com.fongmi.android.tv.api.loader;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import static org.junit.Assert.*;

public class JarArtifactTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private void jar(File file) throws IOException {
        try(var out=new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            // An entry without a time takes the present one, to two seconds: every now and then the same package came out as two.
            ZipEntry entry=new ZipEntry("classes.dex");entry.setTime(0);
            out.putNextEntry(entry);out.write(new byte[]{1,2,3});out.closeEntry();
        }
    }
    private File target(){ return new File(temp.getRoot(),"source.jar"); }
    private JarArtifact.Fetcher offline(){return f->{Files.writeString(f.toPath(),"partial");throw new IOException("connection closed");};}
    private void seed(File target)throws Exception{JarArtifact.load(target,"identity","",100,this::jar,(f,sha)->{});}

    /** One reading of a package of some megabytes: what the loader is told is what the copy is known by afterwards. */
    @Test public void theLoaderIsToldTheHashOfTheFileItLoads()throws Exception{
        File target=target();java.util.List<String> told=new java.util.ArrayList<>();
        JarArtifact.load(target,"identity","",100,this::jar,(f,sha)->told.add(sha));
        JarArtifact.load(target,"identity",hash(target,"MD5"),200,f->fail(),(f,sha)->told.add(sha));
        JarArtifact.load(target,"identity","",300,offline(),(f,sha)->told.add(sha));
        String sha=hash(target,"SHA-256");
        assertEquals(java.util.List.of(sha,sha,sha),told);
        assertEquals(sha,JarArtifact.cachedHash(target,"identity",300));
    }
    @Test public void aStartFromTheSavedConfigurationLoadsTheVerifiedCopyWithoutFetching()throws Exception{
        File target=target();
        assertNull("nothing downloaded yet",JarArtifact.cachedHash(target,"identity",100));
        seed(target);
        String sha=JarArtifact.hash(target,"SHA-256");
        assertEquals(sha,JarArtifact.cachedHash(target,"identity",100+23*60*60*1000L));
        // Another package address, a day old, or a file that is no longer the verified one: the network is asked first.
        assertNull(JarArtifact.cachedHash(target,"other",200));
        assertNull(JarArtifact.cachedHash(target,"identity",100+24*60*60*1000L));
        Files.writeString(target.toPath(),"tampered");
        assertNull(JarArtifact.cachedHash(target,"identity",200));
    }
    @Test public void theRefreshAfterwardsRenewsTheSameCopyAndSavesAnotherForTheNextStart()throws Exception{
        File target=target();seed(target);
        String first=JarArtifact.hash(target,"SHA-256");
        long day=24*60*60*1000L;
        // Same package again, loading nothing: its day starts again.
        JarArtifact.load(target,"identity","",100+day-1,this::jar,(f,sha)->{});
        assertEquals(first,JarArtifact.cachedHash(target,"identity",100+day+5));
        // No answer: the copy stays as it was and keeps its age.
        JarArtifact.load(target,"identity","",100+day,offline(),(f,sha)->{});
        assertEquals(first,JarArtifact.hash(target,"SHA-256"));
        assertNull(JarArtifact.cachedHash(target,"identity",100+2*day));
        // Another package: saved over the copy for the next start.
        JarArtifact.load(target,"identity","",100+day,f->{try(var out=new ZipOutputStream(Files.newOutputStream(f.toPath()))){out.putNextEntry(new ZipEntry("classes.dex"));out.write(new byte[]{9,9});out.closeEntry();}},(f,sha)->{});
        String second=JarArtifact.hash(target,"SHA-256");
        assertNotEquals(first,second);
        assertEquals(second,JarArtifact.cachedHash(target,"identity",100+day+5));
    }
    @Test public void failedDownloadNeverTruncatesPreviousJarAndRetryRecovers()throws Exception{
        File target=target();seed(target);byte[] old=Files.readAllBytes(target.toPath());AtomicInteger calls=new AtomicInteger();
        JarArtifact.load(target,"identity","",200,f->{assertArrayEquals(old,Files.readAllBytes(target.toPath()));if(calls.incrementAndGet()==1)throw new IOException();jar(f);},(f,sha)->{});
        assertEquals(2,calls.get());assertTrue(target.isFile());assertEquals(2,temp.getRoot().list().length);
    }
    @Test public void fallbackRequiresSuccessfulActivationAndExactIdentity()throws Exception{
        File target=target();seed(target);AtomicInteger loads=new AtomicInteger();
        JarArtifact.load(target,"identity","",200,offline(),(f,sha)->loads.incrementAndGet());assertEquals(1,loads.get());
        assertThrows(IOException.class,()->JarArtifact.load(target,"other-revision","",200,offline(),(f,sha)->fail()));
        Files.delete(new File(target+".verified").toPath());
        assertThrows(IOException.class,()->JarArtifact.load(target,"identity","",200,offline(),(f,sha)->fail()));
    }
    @Test public void expiredCorruptAndTamperedCacheCannotLoad()throws Exception{
        File target=target();seed(target);
        assertThrows(IOException.class,()->JarArtifact.load(target,"identity","",100+86400000,offline(),(f,sha)->fail()));
        Files.writeString(target.toPath(),"bad");
        assertThrows(IOException.class,()->JarArtifact.load(target,"identity","",200,offline(),(f,sha)->fail()));
        Files.writeString(new File(target+".verified").toPath(),"200");
        assertThrows(IOException.class,()->JarArtifact.load(target,"identity","",200,offline(),(f,sha)->fail()));
    }
    @Test public void failedInitializationRollsBackAndCannotCreateSuccessMarker()throws Exception{
        File target=target();seed(target);byte[] old=Files.readAllBytes(target.toPath());
        assertThrows(IllegalStateException.class,()->JarArtifact.load(target,"new","",200,this::jar,(f,sha)->{throw new IllegalStateException();}));
        assertArrayEquals(old,Files.readAllBytes(target.toPath()));
        JarArtifact.load(target,"identity","",300,offline(),(f,sha)->{});
    }
    @Test public void htmlOrWrongChecksumNeverLoads()throws Exception{
        assertThrows(IOException.class,()->JarArtifact.load(target(),"identity","",100,f->Files.writeString(f.toPath(),"<html>error</html>"),(f,sha)->fail()));
        assertThrows(IOException.class,()->JarArtifact.load(target(),"identity","00000000000000000000000000000000",100,this::jar,(f,sha)->fail()));
        assertFalse(target().exists());
    }
    @Test public void canceledRequestCannotFallbackOrRetry()throws Exception{
        File target=target();seed(target);AtomicInteger calls=new AtomicInteger();
        assertThrows(IOException.class,()->JarArtifact.load(target,"identity","",200,f->{calls.incrementAndGet();throw new IOException("Canceled");},(f,sha)->fail()));
        assertEquals(1,calls.get());
        try {Thread.currentThread().interrupt();assertThrows(CancellationException.class,()->JarArtifact.load(target,"identity","",200,this::jar,(f,sha)->fail()));}
        finally {Thread.interrupted();}
    }
    @Test public void fallbackDoesNotExtendItsOwnFreshness()throws Exception{
        File target=target();seed(target);String marker=Files.readString(new File(target+".verified").toPath());
        JarArtifact.load(target,"identity","",200,offline(),(f,sha)->{});
        assertEquals(marker,Files.readString(new File(target+".verified").toPath()));
    }
    @Test public void rawDexRemainsSupported()throws Exception{
        JarArtifact.load(target(),"dex","",100,f->Files.write(f.toPath(),new byte[]{'d','e','x','\n','0','3','5',0}),(f,sha)->{});
        assertTrue(target().isFile());
    }
    @Test public void changedRemoteChecksumCannotUseOldVerifiedArtifact()throws Exception{
        File target=target();seed(target);
        assertThrows(IOException.class,()->JarArtifact.load(target,"identity","00000000000000000000000000000000",200,offline(),(f,sha)->fail()));
    }

    private String hash(File file,String algorithm)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(Files.readAllBytes(file.toPath())));
    }
    @Test public void aCopyMatchingTheDeclaredChecksumLoadsWithoutFetchingAndCountsAsVerified()throws Exception {
        File target=target();jar(target);AtomicInteger loads=new AtomicInteger();
        JarArtifact.load(target,"identity",hash(target,"MD5"),100,f->fail("the copy already matches"),(f,sha)->loads.incrementAndGet());
        assertEquals(1,loads.get());
        assertEquals(hash(target,"SHA-256"),JarArtifact.cachedHash(target,"identity",200));
    }
    @Test public void aChangedDeclaredChecksumReplacesTheCopyOnline()throws Exception {
        File target=target();jar(target);
        JarArtifact.load(target,"identity",hash(target,"MD5"),100,f->fail(),(f,sha)->{});
        File updated=temp.newFile("updated.dex");Files.write(updated.toPath(),new byte[]{'d','e','x','\n','0','3','5',0,1,2,3});
        JarArtifact.load(target,"updated-identity",hash(updated,"MD5"),200,f->Files.copy(updated.toPath(),f.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING),(f,sha)->{});
        assertArrayEquals(Files.readAllBytes(updated.toPath()),Files.readAllBytes(target.toPath()));
        assertEquals(hash(updated,"SHA-256"),JarArtifact.cachedHash(target,"updated-identity",300));
    }
    @Test public void withNoAnswerAndNoVerifiedCopyNothingLoads()throws Exception {
        // The first start of a new installation without the network: there is no packaged plugin to fall back on.
        AtomicInteger requests=new AtomicInteger();
        assertThrows(IOException.class,()->JarArtifact.load(target(),"identity","",100,f->{requests.incrementAndGet();throw new IOException("offline");},(f,sha)->fail()));
        assertEquals(2,requests.get());assertFalse(target().exists());
    }
}
