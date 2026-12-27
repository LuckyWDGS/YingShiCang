package com.github.catvod.spider;

/** A packed plugin's stub, as far as PluginPackage asks it (loader() returns a DexClassLoader there). */
public class Init {

    public static Object answer;

    public static Object loader() {
        if (answer instanceof RuntimeException failure) throw failure;
        return answer;
    }
}
