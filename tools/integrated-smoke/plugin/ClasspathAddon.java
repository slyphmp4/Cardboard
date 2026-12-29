package org.cardboardpowered.smoke.addon;

/** This class is packaged only in the additional JAR. */
public final class ClasspathAddon {
    public static void verify(Class<?> plugin) {
        var loader = ClasspathAddon.class.getClassLoader();
        if (loader != plugin.getClassLoader() || !ClasspathAddon.class.getProtectionDomain().getCodeSource()
                .getLocation().getPath().endsWith("/integrated-addon.jar")) {
            throw new AssertionError("addToPluginClasspath lost class ownership for " + plugin);
        }
        try {
            if (loader.loadClass(plugin.getName()) != plugin) throw new AssertionError("Plugin class shadowed");
        } catch (ClassNotFoundException failure) {
            throw new AssertionError("Addon cannot resolve its own plugin", failure);
        }
        System.out.println("PLUGIN_CLASSPATH_PASS " + plugin.getSimpleName());
    }
}
