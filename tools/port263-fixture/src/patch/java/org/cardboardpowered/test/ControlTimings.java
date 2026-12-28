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
import net.minecraft.server.level.ServerLevel;

/** Dedicated, empty CI worlds only. Sample native windows, without Bukkit's rolling averages. */
final class ControlTimings {
    private final ArrayList<Long> samples = new ArrayList<>();
    private final LinkedHashMap<String, Object> stats = new LinkedHashMap<>();
    private final com.sun.management.OperatingSystemMXBean os =
            (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    private final com.sun.management.ThreadMXBean threads =
            ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
    private final ArrayList<Double> batches = new ArrayList<>();
    private boolean loaded;
    private int ticks;
    private long start, cpu, serverCpu, allocated;

    void register() {
        ServerTickEvents.END_SERVER_TICK.register(this::observe);
    }

    private static double generate(ServerLevel level, int firstX) {
        long before = System.nanoTime();
        for (int x = firstX; x < firstX + 4; ++x) {
            for (int z = 70; z < 74; ++z) level.getChunk(x, z);
        }
        return (System.nanoTime() - before) / 1e6;
    }

    private void prepareLoadedWindow(ServerLevel level) {
        if (ticks == 1) {
            for (int x = 70; x < 74; ++x) {
                for (int z = 70; z < 74; ++z) {
                    if (!level.setChunkForced(x, z, true)) throw new AssertionError("Expected a fresh chunk ticket");
                }
            }
        }
        // Separate the six 4x4 squares by more than the generation dependency radius.
        if (ticks % 20 == 0 && ticks <= 120) {
            int firstX = 70 + 32 * (ticks / 20);
            for (int x = firstX; x < firstX + 4; ++x) {
                for (int z = 70; z < 74; ++z) {
                    if (level.getChunkSource().getChunkNow(x, z) != null) throw new AssertionError("Warm batch already loaded");
                }
            }
            batches.add(generate(level, firstX));
        }
    }

    private void observe(MinecraftServer server) {
        if (ticks < 0) return;
        int window = server.getTickTimesNanos().length;
        ticks++;
        if (loaded && ticks <= 120) prepareLoadedWindow(server.overworld());
        if (!loaded && ticks == 1) stats.put("generation_16_ms", generate(server.overworld(), 70));
        // Retain the original 300 + 600 control. Take another 1,200 samples in
        // the same JVM after 2,100 ticks to separate warm-up from steady load.
        if (ticks == 3 * window || ticks == 21 * window) {
            serverCpu = threads.getCurrentThreadCpuTime();
            allocated = threads.getCurrentThreadAllocatedBytes();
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
        String prefix = loaded ? "loaded_" : ticks == 9 * window ? "" : "late_";
        stats.put(prefix + "cpu_cores", (os.getProcessCpuTime() - cpu) / (double) elapsed);
        stats.put(prefix + "server_cpu_us_per_tick", (threads.getCurrentThreadCpuTime() - serverCpu) / (1e3 * samples.size()));
        stats.put(prefix + "allocated_bytes_per_tick", (threads.getCurrentThreadAllocatedBytes() - allocated) / (double) samples.size());
        stats.put(prefix + "tps", samples.size() * 1e9 / elapsed);
        stats.put(prefix + "warmup_ticks", ticks - samples.size());
        stats.put(prefix + "native_ns", java.util.List.copyOf(samples));
        samples.clear();
        if (loaded) {
            var source = server.overworld().getChunkSource();
            for (int x = 70; x < 74; ++x) {
                for (int z = 70; z < 74; ++z) {
                    if (source.getChunkNow(x, z) == null) throw new AssertionError("Lost a forced chunk");
                }
            }
            stats.put("warm_generation_16_ms", batches);
            write("loaded");
            ticks = -1;
            return;
        }
        if (ticks == 9 * window) return;
        stats.put("jvm", System.getProperty("java.runtime.version"));
        stats.put("collectors", ManagementFactory.getGarbageCollectorMXBeans().stream().map(c -> c.getName()).toList());
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        stats.put("heap_committed_mib", heap.getCommitted() / 1048576.0);
        stats.put("heap_before_gc_mib", heap.getUsed() / 1048576.0);
        // Exclude the explicit GC and disk flush from steady-state samples.
        System.gc();
        stats.put("heap_after_gc_mib", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / 1048576.0);
        long save = System.nanoTime();
        server.saveEverything(true, true, true);
        stats.put("save_ms", (System.nanoTime() - save) / 1e6);
        write("native");
        // Preserve the original idle measurements. Only now add chunk tickets,
        // generate fresh terrain and take another 300 + 600 tick window.
        stats.clear();
        loaded = true;
        ticks = 0;
    }

    private void write(String name) {
        try {
            Files.writeString(Path.of(name + ".tmp"), new Gson().toJson(stats));
            Files.move(Path.of(name + ".tmp"), Path.of(name + ".json"));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
