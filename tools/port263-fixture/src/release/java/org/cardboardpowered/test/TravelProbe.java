package org.cardboardpowered.test;

import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

/** Observe six ten-minute walks independently of the client's input and clock. */
public final class TravelProbe implements Listener {
    private final ReleaseProbe plugin;
    private final UUID guest;
    private final boolean restart;
    private BukkitTask task;
    private int visit, samples, moving, entities;
    private double startZ, lastZ;
    private long started;

    TravelProbe(ReleaseProbe plugin, UUID guest, boolean restart) {
        this.plugin = plugin;
        this.guest = guest;
        this.restart = restart;
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!guest.equals(player.getUniqueId()) || player.isOp() || task != null)
            throw new AssertionError("Unexpected guest or overlapping visits");
        var saved = plugin.getConfig();
        var location = player.getLocation();
        int completed = saved.getInt("completed");
        if (completed > 0 && (Math.abs(location.getZ() - saved.getDouble("z")) > 2
                || Math.abs(location.getX() - saved.getDouble("x")) > 2))
            throw new AssertionError("Guest position lost after visit " + completed);
        if (restart) {
            if (completed != 6) throw new AssertionError("Missing travel checkpoints");
            var world = player.getWorld();
            for (int i = 1; i <= completed; ++i) {
                int x = saved.getInt("marker." + i + ".x"), z = saved.getInt("marker." + i + ".z");
                world.getChunkAt(x >> 4, z >> 4);
                if (world.getBlockAt(x, world.getMinHeight() + 1, z).getType() != Material.GOLD_BLOCK)
                    throw new AssertionError("Missing marker " + i);
            }
            plugin.getLogger().info("TRAVEL_RESTORED markers=6 z=" + location.getZ());
            return;
        }
        visit = completed + 1;
        started = System.nanoTime();
        startZ = lastZ = location.getZ();
        samples = moving = entities = 0;
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> sample(player), 20L, 20L);
    }

    private void sample(Player player) {
        var location = player.getLocation();
        if (location.getZ() - lastZ > 1) moving++;
        lastZ = location.getZ();
        if (++samples % 10 == 0) {
            var projectile = player.getWorld().spawnEntity(location.add(0, 3, 0), EntityType.SNOWBALL);
            if (!projectile.isValid()) throw new AssertionError("Failed scheduled spawn");
            projectile.remove();
            entities++;
        }
        if (samples == 120) {
            var world = player.getWorld();
            int x = location.getBlockX(), z = location.getBlockZ();
            var block = world.getBlockAt(x, world.getMinHeight() + 1, z);
            if (block.getType() != Material.DIRT) throw new AssertionError("Unexpected flat terrain");
            block.setType(Material.GOLD_BLOCK, false);
            plugin.getConfig().set("marker." + visit + ".x", x);
            plugin.getConfig().set("marker." + visit + ".z", z);
        }
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        if (restart) return;
        task.cancel();
        task = null;
        long seconds = (System.nanoTime() - started) / 1_000_000_000L;
        var end = event.getPlayer().getLocation();
        double blocks = end.getZ() - startZ;
        if (seconds < 600 || blocks < 1600 || moving < 450 || entities != samples / 10)
            throw new AssertionError("Incomplete walk " + visit + " at " + blocks + " blocks in " + seconds + "s");
        plugin.getConfig().set("completed", visit);
        plugin.getConfig().set("x", end.getX());
        plugin.getConfig().set("z", end.getZ());
        plugin.saveConfig();
        plugin.getLogger().info("TRAVEL_PASS visit=" + visit + " seconds=" + seconds + " blocks=" + blocks
                + " samples=" + samples + " moving=" + moving + " entities=" + entities);
    }
}
