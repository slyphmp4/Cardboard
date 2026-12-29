package io.papermc.paper.plugin.loader;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginClasspathTest {
    @Test
    void directClasspathHasItsOwnOrderedSnapshot(@TempDir Path temp) throws Exception {
        var builder = new PaperClasspathBuilder(null);
        Path first = Files.createFile(temp.resolve("first.jar"));
        Path second = Files.createFile(temp.resolve("second.jar"));
        assertThrows(IllegalArgumentException.class, () -> builder.addToPluginClasspath(temp));
        assertThrows(IllegalArgumentException.class, () -> builder.addToPluginClasspath(temp.resolve("missing")));
        assertSame(builder, builder.addToPluginClasspath(first));
        var snapshot = builder.pluginClasspath();
        builder.addToPluginClasspath(second);
        assertEquals(List.of(first), snapshot);
        assertThrows(UnsupportedOperationException.class, () -> snapshot.add(second));
        assertEquals(List.of(first, second), builder.pluginClasspath());
        assertTrue(builder.buildLibraryPaths().isEmpty());
    }
}
