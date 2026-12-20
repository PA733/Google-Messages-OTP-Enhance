package com.ypemc.messagesotpenhance;

import static org.junit.Assert.*;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LocatorTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    public boolean sample(byte[] input) { return true; }
    public static boolean unrelated(byte[] input) { return true; }

    @Test public void matchRequiresIndependentSignals() {
        String failure = "Invalid OTPGrammarConfig. Cannot deserialize the otp grammar.";
        String refreshed = "OTP patterns refreshed.";
        String unchanged = "No change in OTP patterns.";
        assertTrue(GrammarLocator.matches(List.of(refreshed, unchanged, failure)));
        assertTrue(GrammarLocator.matches(List.of("OtpMessageAnnotator#refreshGrammar",
                "OtpMessageAnnotator#parseGrammar", failure)));
        assertFalse(GrammarLocator.matches(List.of(refreshed, unchanged)));
        assertFalse(GrammarLocator.matches(List.of(refreshed, failure)));
    }

    @Test public void cacheIsInvalidatedAndNoMatchIsNotCached() throws Exception {
        ClassLoader loader = getClass().getClassLoader();
        assertNull(GrammarLocator.resolve(loader,getClass().getName(),"unrelated"));
        Method valid = GrammarLocator.resolve(loader,getClass().getName(),"sample");
        File apk = folder.newFile("base.apk");
        File cache = folder.newFolder("code_cache");
        writeZip(apk,7);
        AtomicInteger hits = new AtomicInteger();
        LocatorCache.Scanner scanner = (path,cl) -> { hits.incrementAndGet(); return valid; };
        assertNull(LocatorCache.locate(apk,cache,loader,(p,l) -> null));
        assertEquals(0,cache.list().length);
        assertEquals(valid,LocatorCache.locate(apk,cache,loader,scanner));
        assertEquals(valid,LocatorCache.locate(apk,cache,loader,scanner));
        assertEquals(1,hits.get());
        long original = apk.lastModified();
        writeZip(apk,8);
        assertTrue(apk.setLastModified(original));
        assertEquals(valid,LocatorCache.locate(apk,cache,loader,scanner));
        assertEquals(2,hits.get());
        Files.write(cache.listFiles()[0].toPath(),new byte[]{1,2,3});
        assertEquals(valid,LocatorCache.locate(apk,cache,loader,scanner));
        assertEquals(3,hits.get());
    }

    @Test public void asiRejectsApkWithoutNativeClassifier() throws Exception {
        File apk = folder.newFile("base.apk");
        writeZip(apk, 7);
        assertNull(AsiLocator.scan(apk.getPath()));
        assertThrows(ClassNotFoundException.class, () ->
                new AsiHost(getClass().getClassLoader(), apk.getPath()));
    }

    @Test public void asiLocatorAnchorsAndAmbiguityGuards() throws Exception {
        assertTrue(AsiLocator.matchesTaskStrings(List.of(
                "SmartSuggestionsProcessor.java", "notificationKey", "key_contextual_actions")));
        assertFalse(AsiLocator.matchesTaskStrings(List.of(
                "SmartSuggestionsProcessor.java", "notificationKey")));
        assertTrue(AsiLocator.matchesResultStrings(List.of(
                "ConversationActions{conversationActions=", ", id=", ", sensitive=")));
        assertFalse(AsiLocator.matchesResultStrings(List.of(
                "ConversationActions{conversationActions=", ", id=")));
        assertTrue(AsiLocator.matchesOptionsStrings(List.of(
                "TextClassifierOptions{coreModelProvider=", ", actionsSuggestionsModelProvider=")));
        assertFalse(AsiLocator.matchesOptionsStrings(List.of(
                "TextClassifierOptions{coreModelProvider=")));

        AsiLocator.Spec spec = new AsiLocator.Spec(
                "qsf", "c", "aips", "aipn", "n", "aisd", "c", "airf", "b");
        AsiLocator.Spec decoded = AsiLocator.Spec.decode(spec.encode());
        assertNotNull(decoded);
        assertArrayEquals(spec.encode(), decoded.encode());
        assertNull(AsiLocator.Spec.decode(new String[]{"only_one"}));
        assertNull(AsiLocator.Spec.decode(new String[]{
                "qsf", "c", "aips", "aipn", "n", "aisd", "c", "airf", "bad/name"}));

        class SingleSample {
            @SuppressWarnings("unused") String only;
            @SuppressWarnings("unused") int count;
            @SuppressWarnings("unused") String run(List<?> items) { return ""; }
        }
        class AmbiguousSample {
            @SuppressWarnings("unused") String first;
            @SuppressWarnings("unused") String second;
            @SuppressWarnings("unused") String a(List<?> items) { return ""; }
            @SuppressWarnings("unused") String b(List<?> items) { return ""; }
        }
        assertEquals("only", AsiHost.uniqueField(SingleSample.class, String.class, false).getName());
        assertEquals("run", AsiHost.uniqueMethod(
                SingleSample.class, false, String.class, List.class).getName());
        assertThrows(NoSuchFieldException.class, () ->
                AsiHost.uniqueField(AmbiguousSample.class, String.class, false));
        assertThrows(NoSuchMethodException.class, () ->
                AsiHost.uniqueMethod(AmbiguousSample.class, false, String.class, List.class));
    }

    private void writeZip(File file, int value) throws Exception {
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) {
            out.putNextEntry(new ZipEntry("classes.dex"));
            out.write(value);
            out.closeEntry();
        }
    }
}
