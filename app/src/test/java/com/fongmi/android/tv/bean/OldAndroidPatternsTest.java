package com.fongmi.android.tv.bean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Android's patterns are ICU's, not Java's. The Java form \p{IsHan} is in ICU's source (regexcmp.cpp) from 63 on, which is
 * Android 10; Android 7 to 9 have 56 to 60 and refuse it, and a class with such a pattern in a constant does not load at
 * all. Neither these tests nor an emulator with a newer Android would show it, so the sources are looked through (found in
 * review before 3.9.0 was released: Episode had one).
 */
public class OldAndroidPatternsTest {

    @Test
    public void noPatternAsksForAJavaStyleProperty() throws IOException {
        List<String> found = new ArrayList<>();
        int read = 0;
        for (String root : new String[]{"src/main/java", "src/leanback/java", "src/mobile/java", "../catvod/src/main/java", "../quickjs/src/main/java"}) {
            Path folder = Paths.get(root);
            if (!Files.isDirectory(folder)) continue;
            List<Path> files;
            try (Stream<Path> all = Files.walk(folder)) {
                files = all.filter(path -> path.toString().endsWith(".java")).toList();
            }
            for (Path file : files) {
                read++;
                for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\n")) {
                    if (line.trim().startsWith("//") || line.trim().startsWith("*")) continue;
                    if (line.matches(".*\\\\\\\\[pP]\\{(Is|java).*")) found.add(file.getFileName() + ": " + line.trim());
                }
            }
        }
        assertTrue("the sources are read: " + read, read > 300);
        assertEquals(List.of(), found);
    }

    @Test
    public void thePartOfAnEpisodeIsReadAsBefore() {
        assertEquals(0, Episode.create("第5集上", "u").getScore("第5集下", 5));
        assertTrue(Episode.create("第5集上", "u").getScore("第5集上", 5) > 0);
        assertTrue(Episode.create("第5集", "u").getScore("第5集", 5) > 0);
    }
}
