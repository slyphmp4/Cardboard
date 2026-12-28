package org.cardboardpowered.test;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;

/** Dedicated, empty CI worlds only. Sample native windows, without Bukkit's rolling averages. */
final class ControlTimings {
    private final ArrayList<Long> samples = new ArrayList<>();
    private final LinkedHashMap<String, Object> stats = new LinkedHashMap<>();
    private final com.sun.management.OperatingSystemMXBean os =
            (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    private int ticks;
    private long start, cpu;

    void register() {
        ServerTickEvents.END_SERVER_TICK.register(this::observe);
    }

    private void observe(MinecraftServer server) {
        if (ticks < 0) return;
        int window = server.getTickTimesNanos().length;
        ticks++;
        if (ticks == 1) {
            long before = System.nanoTime();
            for (int x = 70; x < 74; ++x) {
                for (int z = 70; z < 74; ++z) server.overworld().getChunk(x, z);
            }
            stats.put("generation_16_ms", (System.nanoTime() - before) / 1e6);
        }
        // Retain the original 300 + 600 control. Take another 1,200 samples in
        // the same JVM after 2,100 ticks to separate warm-up from steady load.
        if (ticks == 3 * window || ticks == 21 * window) {
            cpu = os.getProcessCpuTime();
            start = System.nanoTime();
        }
        if (ticks <= 3 * window || ticks % window != 0 || (ticks > 9 * window && ticks <= 21 * window)) return;
        for (long nanos : server.getTickTimesNanos()) {
            if (nanos <= 0) throw new AssertionError("Invalid native tick duration");
            samples.add(nanos);
        }
        if (ticks != 9 * window && ticks != 33 * window) return;
        long elapsed = System.nanoTime() - start;
        String prefix = ticks == 9 * window ? "" : "late_";
        stats.put(prefix + "cpu_cores", (os.getProcessCpuTime() - cpu) / (double) elapsed);
        stats.put(prefix + "tps", samples.size() * 1e9 / elapsed);
        stats.put(prefix + "warmup_ticks", ticks - samples.size());
        stats.put(prefix + "native_ns", java.util.List.copyOf(samples));
        samples.clear();
        if (ticks == 9 * window) return;
        stats.put("jvm", System.getProperty("java.runtime.version"));
        stats.put("collectors", ManagementFactory.getGarbageCollectorMXBeans().stream().map(c -> c.getName()).toList());
        // Exclude the explicit GC and disk flush from steady-state samples.
        System.gc();
        stats.put("heap_after_gc_mib", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / 1048576.0);
        long save = System.nanoTime();
        server.saveEverything(true, true, true);
        stats.put("save_ms", (System.nanoTime() - save) / 1e6);
        ticks = -1;
        try {
            Files.writeString(Path.of("native.tmp"), new Gson().toJson(stats));
            Files.move(Path.of("native.tmp"), Path.of("native.json"));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
