package com.fongmi.android.tv.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The page the TV serves on the network (assets/index.html). */
public class RemotePageTest {

    private static final Pattern TAB = Pattern.compile("<div id=\"tab(\\d)\".*?md-nav-label\">([^<]+)<", Pattern.DOTALL);

    /** Server.getAddress(tab): the TV's QR codes open 推送 and 设置 by number, and so do links kept from before. */
    @Test
    public void theTabsKeepTheirNumbersWithTheRemoteFirst() throws Exception {
        List<String> tabs = new ArrayList<>();
        String page = read("index.html");
        Matcher tab = TAB.matcher(page);
        while (tab.find()) {
            tabs.add(tab.group(1) + tab.group(2));
            assertTrue("panel" + tab.group(1), page.contains("id=\"panel" + tab.group(1) + "\""));
        }
        assertEquals(List.of("6遥控", "1搜索", "2推送", "3弹幕", "4设置", "5本地"), tabs);
    }

    @Test
    public void theLinkThatPromisesARemoteOpensIt() throws Exception {
        assertTrue(read("sources.html").contains("<a href=\"/index.html?tab=6\">遥控与内容推送"));
    }

    @Test
    public void theWordsAreSimplifiedChinese() throws Exception {
        CharsetEncoder simplified = Charset.forName("GB2312").newEncoder();
        for (String name : List.of("index.html", "js/script.js", "sources.html", "js/sources.js")) {
            StringBuilder others = new StringBuilder();
            read(name).chars().filter(c -> Character.isIdeographic(c) && !simplified.canEncode((char) c)).forEach(c -> others.append((char) c));
            assertEquals(name, "", others.toString());
        }
    }

    private static String read(String name) throws Exception {
        File file = new File("src/main/assets/" + name);
        if (!file.isFile()) file = new File("app/src/main/assets/" + name);
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
