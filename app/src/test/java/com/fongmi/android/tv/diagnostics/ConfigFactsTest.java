package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;

import org.junit.Test;

public class ConfigFactsTest {

    /** scripts/test_fetch_logs.py has the same configuration and the same mark: the two must stay alike. */
    static final String CONFIG = "{\"spider\":\"./spider.jar;md5;x\",\"sites\":["
            + "{\"key\":\"drpy_js\",\"name\":\"A\",\"type\":3,\"api\":\"./js/drpy2.min.js?v=2\",\"searchable\":0},"
            + "{\"key\":\"csp_Wo\",\"type\":3,\"api\":\"csp_WoGG\",\"ext\":\"secret\"},"
            + "{\"key\":\"\uD83D\uDC31\",\"type\":3,\"api\":\"csp_Cat\",\"jar\":\"./other.jar\"},"
            + "{\"key\":\"\uFF21\",\"type\":3,\"api\":\"https://example.com/py/a.py\"},"
            + "{\"key\":\"影视\",\"type\":1,\"api\":\"https://example.com/api.php/provide/vod/\"},"
            + "{\"key\":7,\"api\":\"https://example.com/xml?ac=list\"},"
            + "{\"key\":\"csp_Wo\",\"type\":3,\"api\":\"csp_Again\"},{\"name\":\"no key\"},null]}";

    private static ConfigFacts of(String json) {
        return ConfigFacts.of(JsonParser.parseString(json).getAsJsonObject());
    }

    @Test
    public void theMarkIsTheOneTheScriptMakes() {
        assertEquals("6542e2cecc3eee09", of(CONFIG).cfg());
    }

    /** Decoder writes ./ and ../ out with the host the configuration came from. */
    @Test
    public void whereItWasLoadedFromDoesNotChangeTheMark() {
        assertEquals(of(CONFIG).cfg(), of(CONFIG.replace("./js/", "http://192.168.1.8/tv/js/").replace("./other", "http://192.168.1.8/tv/other")).cfg());
        assertEquals(of(CONFIG).cfg(), of(CONFIG.replace("\"name\":\"A\"", "\"name\":\"B\"").replace("\"searchable\":0", "\"searchable\":1")).cfg());
        assertNotEquals(of(CONFIG).cfg(), of(CONFIG.replace("csp_WoGG", "csp_WoGo")).cfg());
        assertNotEquals(of(CONFIG).cfg(), of(CONFIG.replace("影视", "影院")).cfg());
    }

    @Test
    public void theSourcesAreCountedByKind() {
        assertEquals("6 t0=1 t1=1 t3=4 searchable=5 js=1 py=1 jar=2 packages=2", of(CONFIG).sites());
        assertEquals("0 searchable=0 js=0 py=0 jar=0 packages=0", of("{\"sites\":[]}").sites());
        assertEquals("1 t9=1 searchable=0 js=0 py=0 jar=0 packages=0", of("{\"sites\":[{\"key\":\"a\",\"type\":123456789012,\"searchable\":\"no\"}]}").sites());
    }

    @Test
    public void nothingButTheMarkAndNumbersIsKept() {
        ConfigFacts facts = of(CONFIG).plugin("0123456789abcdef".repeat(4));
        // As long as in plugin_package and crash_context, to be found there.
        assertEquals("0123456789ab", facts.plugin());
        assertTrue(facts.toString(), facts.toString().matches("[\\w\\[\\]=, ]+"));
        assertEquals("", facts.plugin(null).plugin());
        assertEquals("", facts.plugin("https://example.com/a.jar").plugin());
    }
}
