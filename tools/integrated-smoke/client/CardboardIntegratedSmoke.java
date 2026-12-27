package org.cardboardpowered.smoke;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.inventory.LoomMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.plugin.Plugin;

/** Disposable client fixture: real owner login and two server lifecycles in one JVM. */
public final class CardboardIntegratedSmoke implements ClientModInitializer {
    private volatile int stage;
    private int world;
    private CompletableFuture<Void> verification;
    private CompletableFuture<Boolean> guestReady;
    private CompletableFuture<Integer> lanMap;
    private Throwable clientProbeFailure;
    private Plugin previousPlugin;
    private Object previousRegistry;
    private int previousMaterialCount = -1;
    private long closeDeadline;
    private boolean worldSettingsClientDone;
    private boolean dialogCleanupChecked;
    private MinecraftServer restartServer;
    private CompletableFuture<Void> restartRequest;
    private long restartDeadline;
    private static final boolean LAN = Boolean.getBoolean("cardboard.smoke.lan");
    private static final Path EXCHANGE = Path.of(System.getProperty("cardboard.smoke.exchange", "."));
    private final long deadline = System.nanoTime() + 600_000_000_000L;

    @Override
    public void onInitializeClient() {
        if (Boolean.getBoolean("cardboard.smoke.guest")) {
            new IntegratedLanGuest().onInitializeClient();
            return;
        }
        System.out.println("INTEGRATED_SMOKE_START");
        me.lucko.fabric.api.permissions.v0.PermissionCheckEvent.EVENT.register((source, permission) -> {
            if (permission.equals("cardboard.smoke.fabric")) return net.fabricmc.fabric.api.util.TriState.TRUE;
            if (permission.equals("cardboard.smoke.denied")) return net.fabricmc.fabric.api.util.TriState.FALSE;
            return net.fabricmc.fabric.api.util.TriState.DEFAULT;
        });
        Thread.ofPlatform().daemon().name("Integrated smoke watchdog").start(() -> {
            try {
                Thread.sleep(420_000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            if (stage != 4) {
                System.err.println("INTEGRATED_SMOKE_WATCHDOG stage=" + stage + " world=" + world);
                Thread.getAllStackTraces().forEach((thread, frames) -> {
                    System.err.println(thread.getName() + " " + thread.getState());
                    for (var frame : frames) System.err.println("  at " + frame);
                });
                System.exit(1);
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {
        try {
            ConfigurationDialogClientSmoke.tick(client);
            if (System.nanoTime() > deadline) throw new AssertionError("Client smoke timed out at stage " + stage);
            if (stage == 0 && client.isGameLoadFinished() && client.gui.overlay() == null) {
                createWorld(client);
            } else if (stage == 1 && client.player != null && client.getSingleplayerServer() != null) {
                clientProbeFailure = null;
                try {
                    exerciseClientCopies(client);
                } catch (Throwable error) {
                    // Run the server probes too, so client failures cannot hide server regressions.
                    clientProbeFailure = error;
                    error.printStackTrace();
                }
                MinecraftServer server = client.getSingleplayerServer();
                UUID owner = client.getUser().getProfileId();
                verification = CompletableFuture.runAsync(() -> verifyServer(server, owner), server);
                stage = 2;
            } else if (stage == 2 && verification.isDone()) {
                verification.join();
                if (!worldSettingsClientDone) {
                    if (!WorldSettingsSmoke.finishClient(client)) return;
                    worldSettingsClientDone = true;
                }
                if (!ServerAliasClientSmoke.finish(client)) return;
                if (!BrigadierClientSmoke.finish(client)) return;
                if (!ClickDialogClientSmoke.finish(client)) return;
                if (!DialogClientSmoke.finish(client)) return;
                if (!ConfigurationDialogClientSmoke.finish(client)) return;
                if (clientProbeFailure != null) throw new AssertionError("Client entity probes failed", clientProbeFailure);
                if (LAN) {
                    var server = client.getSingleplayerServer();
                    // Disposable CI profiles have no Microsoft session. Still use vanilla LAN publication and real TCP login.
                    server.setUsesAuthentication(false);
                    int port = 25576 + world;
                    require(server.publishServer(MinecraftServer.MultiplayerScope.LAN, false, port), "LAN publication failed");
                    Files.createDirectories(EXCHANGE);
                    Files.writeString(EXCHANGE.resolve("ready-" + world), Integer.toString(port));
                    System.out.println("INTEGRATED_LAN_HOST_READY " + world);
                    stage = 5;
                } else closeWorld(client);
            } else if (stage == 5 && Files.exists(EXCHANGE.resolve("joined-" + world))) {
                var server = client.getSingleplayerServer();
                // The client may have the world before the server has received
                // the loaded acknowledgement. Until then vanilla rejects PvP.
                if (guestReady == null) {
                    guestReady = CompletableFuture.supplyAsync(() -> {
                        var id = net.minecraft.core.UUIDUtil.createOfflinePlayerUUID("SmokeGuest");
                        var guest = server.getPlayerList().getPlayer(id);
                        return guest != null && guest.connection.hasClientLoaded() && guest.getInvulnerableTime() <= 0;
                    }, server);
                    return;
                }
                if (!guestReady.isDone()) return;
                boolean ready = guestReady.join();
                guestReady = null;
                if (!ready) return;
                verification = CompletableFuture.runAsync(() -> verifyLanGuest(server), server);
                stage = 6;
            } else if (stage == 6 && verification.isDone()) {
                verification.join();
                if (!PlayerStateSmoke.finished()) {
                    verification = CompletableFuture.runAsync(PlayerStateSmoke::poll, client.getSingleplayerServer());
                    return;
                }
                lanMap = CompletableFuture.supplyAsync(() -> LanMapSmoke.send(world), client.getSingleplayerServer());
                stage = 7;
            } else if (stage == 7 && lanMap.isDone()) {
                int id = lanMap.join();
                if (!LanMapSmoke.received(client, id, false, world)) return;
                Files.writeString(EXCHANGE.resolve("map-" + world), Integer.toString(id));
                Files.writeString(EXCHANGE.resolve("verified-" + world), "PASS");
                stage = 9;
            } else if (stage == 9) {
                if (Files.exists(EXCHANGE.resolve("left-" + world))) closeWorld(client);
            } else if (stage == 8) {
                require(System.nanoTime() < restartDeadline, "Integrated restart API did not stop its world");
                if (!restartRequest.isDone()) return;
                restartRequest.join();
                if (!restartServer.isStopped()) return;
                client.disconnect(new TitleScreen(), false);
                require(CraftServer.INSTANCE == null && Bukkit.getServer() == null, "Bukkit singleton survived restart");
                require(!org.cardboardpowered.CardboardMod.isAfterWorldLoad, "World-loaded flag survived restart");
                restartServer = null; restartRequest = null;
                closeDeadline = System.nanoTime() + 5_000_000_000L;
                stage = 3;
                System.out.println("INTEGRATED_RESTART_PASS " + world);
            } else if (stage == 3 && client.getSingleplayerServer() == null && client.level == null) {
                if (!dialogCleanupChecked) {
                    DialogClientSmoke.assertCleaned();
                    ConfigurationDialogClientSmoke.assertCleaned();
                    dialogCleanupChecked = true;
                }
                var remaining = Thread.getAllStackTraces().keySet().stream()
                        .filter(Thread::isAlive).map(Thread::getName)
                        .filter(name -> name.equals("Cardboard metrics")
                                || name.startsWith("Paper Scheduler Thread")
                                || name.startsWith("Craft Async Scheduler Management Thread")
                                || name.startsWith("Folia Async Scheduler Thread")
                                || name.equals("Spigot Watchdog Thread")
                                || name.startsWith("Cardboard Configuration "))
                        .toList();
                if (!remaining.isEmpty()) {
                    require(System.nanoTime() < closeDeadline, "World threads survived close: " + remaining);
                    return;
                }
                if (world < 2) {
                    createWorld(client);
                } else {
                    Files.writeString(Path.of("integrated-smoke.success"), "Two worlds, real owner UUID, one pre-login/login each, fresh plugin command and Fabric permissions verified.\n");
                    System.out.println("INTEGRATED_SMOKE_PASS");
                    stage = 4;
                    client.stop();
                }
            }
        } catch (Throwable error) {
            error.printStackTrace();
            System.err.println("INTEGRATED_SMOKE_FAILED stage=" + stage + " world=" + world);
            System.exit(1);
        }
    }

    private void closeWorld(Minecraft client) {
        restartServer = client.getSingleplayerServer();
        var bukkit = Bukkit.getServer();
        int closingWorld = world;
        restartDeadline = System.nanoTime() + 60_000_000_000L;
        restartRequest = CompletableFuture.runAsync(() -> {
            String previous = org.spigotmc.SpigotConfig.restartScript;
            try {
                DialogClientSmoke.prepareStop();
                Path script = Path.of("integrated-restart-fixture.sh").toAbsolutePath();
                Files.writeString(script, "#!/bin/sh\nprintf bad > integrated-script-ran\n");
                org.spigotmc.SpigotConfig.restartScript = script.toString();
                if (closingWorld == 1) bukkit.restart(); else bukkit.spigot().restart();
            } catch (Exception failure) { throw new IllegalStateException(failure); }
            finally { org.spigotmc.SpigotConfig.restartScript = previous; }
        }, restartServer);
        stage = 8;
    }

    private void verifyLanGuest(MinecraftServer server) {
        try {
            UUID id = net.minecraft.core.UUIDUtil.createOfflinePlayerUUID("SmokeGuest");
            var guest = Bukkit.getPlayer(id);
            require(guest != null && guest.isOnline(), "TCP guest did not reach Bukkit with its offline UUID");
            require(Bukkit.getOnlinePlayers().size() == 2, "Owner and guest are not online together");
            require(!guest.isOp(), "LAN guest unexpectedly became an operator");
            var restart = Bukkit.getServer().getCommandMap().getCommand("restart");
            require(restart != null && !restart.testPermissionSilent(guest), "LAN guest can use the restart command");
            restart.execute(guest, "restart", new String[0]);
            Plugin plugin = Bukkit.getPluginManager().getPlugin("IntegratedSmoke");
            plugin.getClass().getMethod("verifyLogin", UUID.class).invoke(plugin, id);
            require(guest.hasPermission("cardboard.smoke.fabric"), "Guest Fabric permission grant was lost");
            require(!guest.hasPermission("cardboard.smoke.denied"), "Guest Fabric denial was lost");
            var owner = Bukkit.getOnlinePlayers().stream().filter(online -> !online.getUniqueId().equals(id)).findFirst().orElseThrow();
            WinterPvPSmoke.verify(plugin, owner, (org.bukkit.craftbukkit.entity.CraftPlayer) guest);
            WorldEffectsSmoke.verify((org.bukkit.craftbukkit.entity.CraftPlayer) owner, (org.bukkit.craftbukkit.entity.CraftPlayer) guest);
            WorldSettingsSmoke.finishGuest();
            PlayerStateSmoke.begin((org.bukkit.craftbukkit.entity.CraftPlayer) owner, (org.bukkit.craftbukkit.entity.CraftPlayer) guest);
            System.out.println("INTEGRATED_LAN_HOST_PASS " + world + " guest=" + id);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(error);
        }
    }

    private void createWorld(Minecraft client) {
        ConfigurationDialogClientSmoke.prepareWorld();
        world++;
        worldSettingsClientDone = false;
        dialogCleanupChecked = false;
        stage = 1;
        String name = (world == 1 ? "Cardboard-Smoke-" : "cardboard-smoke-") + world;
        System.out.println("INTEGRATED_SMOKE_CREATE " + name);
        var settings = new LevelSettings(name, GameType.CREATIVE,
                new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true,
                WorldDataConfiguration.DEFAULT);
        client.createWorldOpenFlows().createFreshLevel(name, settings, new WorldOptions(42L, false, false),
                WorldPresets::createNormalWorldDimensions, new TitleScreen());
    }

    private void verifyServer(MinecraftServer server, UUID owner) {
        try {
            require(Bukkit.getServer() != null, "Bukkit was not initialized");
            var player = Bukkit.getPlayer(owner);
            require(player != null, "Owner UUID was replaced during login: " + owner);
            require(player.getGameMode() == org.bukkit.GameMode.CREATIVE, "Stored singleplayer game mode was overwritten");
            Plugin plugin = Bukkit.getPluginManager().getPlugin("IntegratedSmoke");
            require(plugin != null && plugin.isEnabled(), "Smoke plugin was not enabled");
            Plugin bootstrapPlugin = Bukkit.getPluginManager().getPlugin("IntegratedBootstrap");
            require(bootstrapPlugin != null && bootstrapPlugin.isEnabled(), "Paper fixture was not enabled");
            require(Integer.parseInt(System.getProperty("cardboard.smoke.bootstrap.count", "0")) == world,
                    "Paper bootstrapper did not run once per world");
            require(Integer.parseInt(System.getProperty("cardboard.smoke.compose.count", "0")) == world,
                    "Registry compose handler was late, missing, or retained from the previous world");
            require(plugin != previousPlugin, "Previous world's plugin instance was reused");
            require(Bukkit.getPluginCommand("smokeworld") != null
                    && Bukkit.getPluginCommand("smokeworld").getPlugin() == plugin, "Stale command owner");
            plugin.getClass().getMethod("verifyLogin", UUID.class).invoke(plugin, owner);
            require(!player.getWorld().canGenerateStructures() && !player.getWorld().hasBonusChest(),
                    "WorldOptions(false, false) reported structures or a bonus chest");
            for (var loaded : Bukkit.getWorlds()) {
                require(Bukkit.getWorld(loaded.getName().toUpperCase(java.util.Locale.ROOT)) == loaded,
                        "Case-insensitive world lookup failed for " + loaded.getName());
            }
            var level = server.overworld();
            var outside = new net.minecraft.core.BlockPos(524288, level.getMaxY() + 1, 524288);
            var chunks = level.getChunkSource();
            int cx = outside.getX() >> 4, cz = outside.getZ() >> 4;
            require(chunks.getChunkNow(cx, cz) == null, "Probe chunk already loaded");
            require(!level.setBlock(outside, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2)
                    && chunks.getChunkNow(cx, cz) == null, "Out-of-height write loaded a chunk");
            System.out.println("WORLD_INVALID_WRITE_NO_CHUNK_PASS");
            var phase = level.environmentAttributes().getDimensionValue(
                    net.minecraft.world.attribute.EnvironmentAttributes.MOON_PHASE);
            require(player.getWorld().getMoonPhase().ordinal() == phase.ordinal(), "Moon phase differs from native environment");
            DedicatedLuckPermsSmoke.verifyWhitelistSettings(server);
            EntityEventSmoke.verifyServer(server.getPlayerList().getPlayer(owner), plugin);
            DragonBattleSmoke.verify(server.getPlayerList().getPlayer(owner));
            require(player.hasPermission("cardboard.smoke.fabric"), "Fabric permission grant was lost");
            require(!player.hasPermission("cardboard.smoke.denied"), "Fabric denial was lost");
            // Exercise property-backed API methods against an IntegratedServer.
            Bukkit.getServer().getViewDistance();
            Bukkit.getServer().getSimulationDistance();
            Bukkit.getServer().getWorldType();
            Bukkit.getServer().getMaxWorldSize();
            Bukkit.getServer().getSpawnRadius();
            int recipes = 0;
            var iterator = Bukkit.recipeIterator();
            while (iterator.hasNext()) {
                iterator.next();
                recipes++;
            }
            require(recipes > 0, "Recipe conversion returned no recipes");
            Object registry = io.papermc.paper.registry.PaperRegistryAccess.instance()
                    .getNativeRegistry(net.minecraft.core.registries.Registries.ENCHANTMENT);
            require(registry != null && registry != previousRegistry, "Previous world's native registry was reused");
            int materials = org.bukkit.Material.values().length;
            require(previousMaterialCount == -1 || previousMaterialCount == materials, "Materials were appended again for the second world");
            previousMaterialCount = materials;
            previousRegistry = registry;
            previousPlugin = plugin;
            WorldSettingsSmoke.begin(server.getPlayerList().getPlayer(owner), LAN);
            ServerAliasClientSmoke.begin(server);
            BrigadierClientSmoke.begin(server, owner);
            ClickDialogClientSmoke.begin(server, owner);
            DialogClientSmoke.begin(server, owner);
            ConfigurationDialogClientSmoke.begin(server, owner);
            System.out.println("INTEGRATED_SMOKE_WORLD_PASS " + world + " owner=" + owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static void exerciseClientCopies(Minecraft client) {
        var inventory = client.player.getInventory();
        new EnchantmentMenu(1, inventory, ContainerLevelAccess.NULL);
        new GrindstoneMenu(2, inventory, ContainerLevelAccess.NULL);
        new LoomMenu(3, inventory, ContainerLevelAccess.NULL);
        new StonecutterMenu(4, inventory, ContainerLevelAccess.NULL);
        client.player.setPose(Pose.CROUCHING);
        client.player.setAirSupply(250);
        require(client.player.getAirSupply() == 250, "Client air prediction was cancelled");
        new ItemEntity(client.level, client.player.getX(), client.player.getY(), client.player.getZ(), new ItemStack(Items.DIRT)).tick();
        EntityEventSmoke.verifyClient(client);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}


