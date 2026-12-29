package org.cardboardpowered.smoke.loader;

import io.papermc.paper.plugin.loader.PluginClasspathBuilder;
import io.papermc.paper.plugin.loader.PluginLoader;
import java.nio.file.Path;

public final class ClasspathProbeLoader implements PluginLoader {
    @Override public void classloader(PluginClasspathBuilder builder) {
        builder.addToPluginClasspath(Path.of("fixture-libs/integrated-addon.jar"));
    }
}
