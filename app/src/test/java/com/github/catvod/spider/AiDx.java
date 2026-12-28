package com.github.catvod.spider;

import com.github.catvod.crawler.Spider;

/** Test-only shape of the provider's build in Java alone. */
public class AiDx extends Spider {

    private final java.util.HashMap<String, String> kept = new java.util.HashMap<>();
    private final String[] names = {};
    private int page;

    @Override public void init(android.content.Context context, String extend) throws Exception {
    }

    /** The shape under the plugin's own name, which the bridge of old (AiDj) has on this class path. */
    public static Spider named(Class<? extends Spider> shape) throws Exception {
        String here = shape.getName(), plugin = here.replace(shape.getSimpleName(), "AiDj");
        if (here.length() != plugin.length()) throw new IllegalArgumentException("nothing in the class file may move");
        byte[] file = shape.getResourceAsStream(shape.getSimpleName() + ".class").readAllBytes();
        byte[] renamed = new String(file, "ISO-8859-1").replace(shape.getSimpleName(), "AiDj").getBytes("ISO-8859-1");
        Class<?> type = new ClassLoader(shape.getClassLoader()) {
            Class<?> define() { return defineClass(plugin, renamed, 0, renamed.length); }
        }.define();
        return (Spider) type.getDeclaredConstructor().newInstance();
    }
}
