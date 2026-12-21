package org.cardboardpowered.test;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

/** Explicitly enabled only by the disposable process-restart runner. */
final class ServerRestartFixture {
    private static boolean enabled() { return Boolean.getBoolean("cardboard.restartFixture"); }
    static void started() {
        if (enabled()) write("restart-fixture-started.json", Map.of("pid", ProcessHandle.current().pid()));
    }
    static void stopped() {
        if (enabled()) write("restart-fixture-disabled-" + ProcessHandle.current().pid() + ".json",
                Map.of("pid", ProcessHandle.current().pid(), "primaryThread", Bukkit.isPrimaryThread()));
    }
    static boolean command(JavaPlugin plugin, CommandSender sender, String[] args) {
        if (args.length != 2 || !args[0].equals("serverops")) return false;
        if (!enabled()) throw new IllegalStateException("Restart fixture flag is absent");
        String mode = args[1];
        if (mode.equals("unload") || mode.equals("verify-unload")) {
            var nether = Bukkit.getWorlds().stream()
                    .filter(w -> w.getEnvironment() == org.bukkit.World.Environment.NETHER).findFirst().orElseThrow();
            var marker = nether.getBlockAt(4, 110, 4);
            var expected = org.bukkit.Material.LIME_GLAZED_TERRACOTTA;
            var key = new org.bukkit.NamespacedKey(plugin, "unload_marker");
            var type = org.bukkit.persistence.PersistentDataType.STRING;
            var data = nether.getPersistentDataContainer();
            if (mode.equals("unload")) {
                if (!Bukkit.getOnlinePlayers().isEmpty()) throw new AssertionError("Expected an empty test server");
                class Cancel implements org.bukkit.event.Listener {
                    @org.bukkit.event.EventHandler public void unload(org.bukkit.event.world.WorldUnloadEvent event) {
                        if (event.getWorld() == nether) event.setCancelled(true);
                    }
                }
                var cancel = new Cancel();
                Bukkit.getPluginManager().registerEvents(cancel, plugin);
                try {
                    if (Bukkit.unloadWorld(nether, true) || Bukkit.getWorld(nether.getName()) != nether)
                        throw new AssertionError("Cancelled unload removed the Nether");
                } finally {
                    org.bukkit.event.HandlerList.unregisterAll(cancel);
                }
                data.set(key, type, "before");
                nether.save(true);
                nether.setAutoSave(false);
                data.set(key, type, "after");
                marker.setType(expected, false);
                if (!Bukkit.unloadWorld(nether, true) || Bukkit.getWorld(nether.getName()) != null
                        || Bukkit.getWorld(nether.getUID()) != null || nether.isAutoSave())
                    throw new AssertionError("Explicit unload did not remove the world or preserve its save flag");
            } else if (marker.getType() != expected || !"after".equals(data.get(key, type))) {
                throw new AssertionError("Block or plugin data lost on Nether unload with save=true");
            }
            sender.sendMessage("SERVER_OPS_PASS " + mode);
            return true;
        }
        if (!java.util.Set.of("api", "spigot", "command").contains(mode)) throw new IllegalArgumentException(mode);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Runnable request = () -> {
                write("restart-fixture-request.json", Map.of("pid", ProcessHandle.current().pid(), "primaryThread", Bukkit.isPrimaryThread(), "mode", mode));
                if (mode.equals("api")) { Bukkit.getServer().restart(); Bukkit.getServer().restart(); }
                else if (mode.equals("spigot")) { Bukkit.getServer().spigot().restart(); Bukkit.getServer().spigot().restart(); }
                else write("restart-fixture-command.json", Map.of("dispatched", Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "restart")));
            };
            if (mode.equals("spigot")) Thread.ofPlatform().daemon().name("Restart fixture async caller").start(request);
            else request.run();
        }, 5);
        sender.sendMessage("SERVER_OPS_RESTART_ARMED " + mode);
        return true;
    }
    private static void write(String file, Map<String, ?> data) {
        try { Files.writeString(Path.of(file), new Gson().toJson(data)); }
        catch (Exception failure) { throw new IllegalStateException("Cannot write restart fixture proof", failure); }
    }
}
