package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class DeviceReportTest {

    private static final String CFG = "0123456789abcdef";

    private static JsonObject read(String encoded) {
        return JsonParser.parseString(new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    /** The longest there can be: every part at its limit. */
    private static Map<String, String> longest() {
        ConfigFacts facts = new ConfigFacts(CFG, "9999 t0=9999 t1=9999 t2=9999 t3=9999 t4=9999 t5=9999 t6=9999 t7=9999 t8=9999 t9=9999 searchable=9999 js=9999 py=9999 jar=9999 packages=9999", CFG);
        String state = "cancelled cfg=" + CFG + " " + "x".repeat(80);
        return ConfigReport.facts(facts, true, true, Map.of("load", state, "before", state));
    }

    private static Map<String, Object> report(int decoders) {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("model", "电视");
        report.put("config", longest());
        report.put("decoders", Map.of("video/avc", List.of("d".repeat(decoders))));
        return report;
    }

    @Test
    public void theConfigurationTakesLittleOfTheHeader() {
        JsonObject read = read(DeviceReport.encode(report(1)));
        assertEquals(CFG, read.getAsJsonObject("config").get("cfg").getAsString());
        assertEquals("yes", read.getAsJsonObject("config").get("catalog").getAsString());
        assertEquals("yes", read.getAsJsonObject("config").get("paused").getAsString());
        int without = DeviceReport.encode(Map.of("model", "电视")).length();
        int with = DeviceReport.encode(Map.of("model", "电视", "config", longest())).length();
        // The longest facts seen without it were 3738 characters.
        assertTrue(String.valueOf(with - without), with - without < 1000);
    }

    @Test
    public void tooLongItGivesUpTheDecodersAndKeepsTheConfiguration() {
        assertTrue(read(DeviceReport.encode(report(100))).has("decoders"));
        String encoded = DeviceReport.encode(report(6000));
        assertTrue(encoded.length() <= DeviceReport.MAX_ENCODED_LENGTH);
        assertFalse(read(encoded).has("decoders"));
        assertTrue(read(encoded).has("config"));
        assertEquals("", DeviceReport.encode(Map.of("model", "m".repeat(6000))));
    }

    /** Without a configuration held (loading paused after crashes) the last load's mark is what there is. */
    @Test
    public void withNothingLoadedTheLastLoadIsStillTold() {
        Map<String, String> facts = ConfigReport.facts(null, false, true, Map.of("before", "cut cfg=" + CFG + " step=plugin"));
        assertEquals(Map.of("catalog", "no", "paused", "yes", "before", "cut cfg=" + CFG + " step=plugin"), facts);
    }
}
