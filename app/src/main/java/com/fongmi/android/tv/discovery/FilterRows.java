package com.fongmi.android.tv.discovery;

import java.util.List;

/**
 * What the filter panel's rows are, apart from the views. 电视筛选 listed 电视剧形式 and 综艺形式 one under the other,
 * and only one of the two can apply: with 电视剧 picked the variety forms did nothing and looked odd (user
 * 2026-12-23). They share one place now, 形式, under 类型: the forms of the type in force, or a grey line while
 * there are none. The place comes and goes only with the panel, never while it is open.
 */
public final class FilterRows {
    public static final String TYPE = "type";
    public static final String FORM_LABEL = "形式";
    private static final String TV = "tv_form", SHOW = "show_form";

    private FilterRows() {}

    public static boolean isForm(String key) {
        return TV.equals(key) || SHOW.equals(key);
    }

    /** The row whose forms belong to a type, null for 不限. */
    public static String formOf(String type) {
        return "电视剧".equals(type) ? TV : "综艺".equals(type) ? SHOW : null;
    }

    /**
     * The grey line in the 形式 place. At 不限 it names no type: a configuration may have no variety, and before the
     * first round has ended nobody knows. 暂时: a source that has not answered yet may still bring forms.
     */
    public static String note(String type) {
        return formOf(type) == null ? "选定类型后，可在这里再细分" : "当前片源暂时没有细分的" + type + "形式";
    }

    /** How many rows the panel draws for these keys: both form rows are one. */
    public static int count(List<String> keys) {
        int forms = (int) keys.stream().filter(FilterRows::isForm).count();
        return keys.size() - Math.max(0, forms - 1);
    }

    /** The panel's height in dp with all its rows on screen. */
    public static int height(int rows) {
        return 62 + rows * 40;
    }

    /** Where a row starts when the panel opens: at its beginning when the selected option shows there, else with that option in the middle. */
    public static int scroll(int left, int right, int viewport) {
        return right <= viewport ? 0 : Math.max(0, (left + right - viewport) / 2);
    }
}
