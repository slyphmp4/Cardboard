package org.cardboardpowered.test;

import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

/** Shared by the unmodified 26.3 server binary and the port on disposable CI worlds. */
final class TickSampler {
    private org.bukkit.scheduler.BukkitTask tickSampler;
    private final java.util.List<Long> ticksNanos = new java.util.ArrayList<>();

    boolean handle(JavaPlugin plugin, CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equals("start-timing") && tickSampler == null) {
            ticksNanos.clear();
            // The server exposes a rolling window. Sample one window per full rotation.
            int window = Bukkit.getServer().getTickTimes().length;
            if (window == 0) throw new IllegalStateException("Empty server tick history");
            tickSampler = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                for (long tick : Bukkit.getServer().getTickTimes()) if (tick > 0) ticksNanos.add(tick);
            }, window, window);
            sender.sendMessage("PORT264_TIMING_STARTED");
            return true;
        }
        if (args.length == 1 && args[0].equals("stop-timing") && tickSampler != null) {
            tickSampler.cancel();
            tickSampler = null;
            try {
                Files.writeString(plugin.getDataFolder().toPath().resolve("ticks.json"), new GsonBuilder().create().toJson(ticksNanos));
            } catch (java.io.IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
            sender.sendMessage("PORT264_TIMING_SAVED");
            return true;
        }
        return false;
    }
}
