package org.cardboardpowered.test;

import com.google.gson.GsonBuilder;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.SignText;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.plugin.java.JavaPlugin;

/** Public API probes; the mod-specific cases use reflection so Paper can run the same JAR. */
public final class Port263AuditPlugin extends JavaPlugin implements org.bukkit.event.Listener {
    private final Map<String, String> results = new LinkedHashMap<>();
    private boolean running;
    private World anchorWorld;
    private int anchorX, anchorZ;
    private int reloadEvents;
    private final TickSampler timings = new TickSampler();
    private org.bukkit.permissions.PermissionAttachment grant;
    private java.util.UUID directGuest;
    private int deniedAttempts;
    private int permittedCalls;

    private final java.util.Set<java.util.UUID> naturalEvents = new java.util.HashSet<>();
    private boolean cancelledNatural = true;

    @org.bukkit.event.EventHandler
    public void trackNaturalEvent(org.bukkit.event.entity.CreatureSpawnEvent event) {
        if (event.getSpawnReason() != org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.NATURAL
                || !Files.exists(java.nio.file.Path.of("observe-spawns"))) return;
        var id = event.getEntity().getUniqueId();
        require(Bukkit.isPrimaryThread() && event.getEntity().getEntitySpawnReason() == event.getSpawnReason(),
                "Natural spawn on wrong thread or with inconsistent spawn reason " + id);
        require(naturalEvents.add(id), "Duplicate natural event " + id);
        getLogger().info("NATURAL_BUKKIT id=" + id);
        if (!cancelledNatural && event.getEntity().getSpawnCategory() == org.bukkit.entity.SpawnCategory.MONSTER
                && !(event.getEntity() instanceof org.bukkit.entity.Slime)) {
            cancelledNatural = true;
            event.setCancelled(true);
            getLogger().info("NATURAL_CANCELLED id=" + id);
            Bukkit.getScheduler().runTask(this, () -> {
                require(!event.getEntity().isValid() && Bukkit.getEntity(id) == null, "Cancelled mob survived " + id);
                getLogger().info("NATURAL_ABSENT id=" + id);
            });
        }
    }

    @org.bukkit.event.EventHandler
    public void sendMigratedMap(org.bukkit.event.player.PlayerJoinEvent event) throws java.io.IOException {
        if (!Files.exists(java.nio.file.Path.of("observe-spawns"))) return;
        cancelledNatural = false;
        if (Files.exists(java.nio.file.Path.of("limited-spawns"))) {
            var world = event.getPlayer().getWorld();
            var monsters = org.bukkit.entity.SpawnCategory.MONSTER;
            world.setSpawnLimit(monsters, 0);
            getLogger().info("SPAWN_CLOSED");
            Bukkit.getScheduler().runTaskLater(this, () -> {
                world.setSpawnLimit(monsters, 48);
                world.setTicksPerSpawns(monsters, 3);
                getLogger().info("SPAWN_REOPENED");
            }, 100L);
        }
        int id = Integer.parseInt(Files.readString(java.nio.file.Path.of("migration-map-id.txt")));
        var player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            var map = Bukkit.getMap(id);
            var custom = new org.bukkit.map.MapRenderer(true) {
                @Override public void render(org.bukkit.map.MapView view, org.bukkit.map.MapCanvas canvas,
                                             org.bukkit.entity.Player viewer) {
                    if (player.equals(viewer)) canvas.setPixel(11, 12, (byte) 68);
                }
            };
            map.addRenderer(custom);
            try {
                player.sendMap(map);
            } finally {
                require(map.removeRenderer(custom), "Custom renderer was lost");
            }
        }, 40L);
    }

    @org.bukkit.event.EventHandler
    public void observeGuestKick(org.bukkit.event.player.PlayerKickEvent event) {
        if (!event.getPlayer().getName().equals("DirectGuest")) return;
        if ("cancel-probe".equals(event.getReason())) {
            event.setCancelled(true);
            getLogger().info("DIRECT_KICK_CANCELLED");
        } else if ("exit-probe".equals(event.getReason())) {
            getLogger().info("DIRECT_KICK_ACCEPTED");
        }
    }

    @org.bukkit.event.EventHandler
    public void observeGuestQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        if (event.getPlayer().getName().equals("DirectGuest")) {
            getLogger().info("DIRECT_QUIT DirectGuest round=" + permittedCalls);
        }
    }

    @org.bukkit.event.EventHandler
    public void observeDeniedCommand(org.bukkit.event.player.PlayerCommandPreprocessEvent event) {
        if (event.getPlayer().getName().equals("DirectGuest") && event.getMessage().startsWith("/cbpermprobe denied ")) {
            deniedAttempts++;
            getLogger().info("DIRECT_ATTEMPT " + event.getMessage());
        }
    }

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        if (Boolean.getBoolean("cardboard.testMessaging")) new PlayMessageProbe(this);
        ServerRestartFixture.started();
    }

    @Override public void onDisable() { ServerRestartFixture.stopped(); }

    @org.bukkit.event.EventHandler
    public void onRemoteCommand(org.bukkit.event.server.RemoteServerCommandEvent event) {
        if (event.getCommand().equals("port263audit cancel")) {
            event.setCancelled(true);
            event.getSender().sendMessage("PORT263_REMOTE_CANCELLED");
        } else if (event.getCommand().equals("port263audit_redirect")) {
            event.setCommand("port263audit status");
        }
    }

    @org.bukkit.event.EventHandler
    public void onResourcesReloaded(io.papermc.paper.event.server.ServerResourcesReloadedEvent event) {
        if (event.getCause() == io.papermc.paper.event.server.ServerResourcesReloadedEvent.Cause.PLUGIN) reloadEvents++;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!command.getName().equals("cbjoinprobe")) return null;
        return args.length == 1 && "ready".startsWith(args[0]) ? List.of("ready") : List.of();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("cbpermprobe")) {
            require(args.length == 2 && args[0].equals("allowed") && grant != null
                    && sender.hasPermission("port263audit.switched"), "Unauthorised guest command executed");
            var player = (org.bukkit.entity.Player) sender;
            require(player.getUniqueId().equals(directGuest) && Integer.parseInt(args[1]) == ++permittedCalls,
                    "Unexpected permitted invocation");
            player.removeAttachment(grant);
            grant = null;
            require(!player.hasPermission("port263audit.switched"), "Guest retained revoked permission");
            player.updateCommands();
            getLogger().info("DIRECT_PERMITTED " + player.getName() + " round=" + args[1]);
            return true;
        }
        if (command.getName().equals("cbjoinprobe")) {
            require(sender instanceof org.bukkit.entity.Player && !sender.isOp() && !sender.hasPermission("port263audit.run"),
                    "Expected the original non-op player");
            if (args.length == 1 && args[0].equals("kick")) {
                var guest = (org.bukkit.entity.Player) sender;
                require(guest.getUniqueId().equals(directGuest) && permittedCalls == 2 && grant == null,
                        "Unexpected final kick request");
                guest.kickPlayer("exit-probe");
                return true;
            }
            require(args.length == 2 && args[0].equals("ready") && args[1].matches("[12]"), "Unexpected round");
            var key = new NamespacedKey("cardboard_port263_fixture", "probe");
            require(Registry.ENTITY_TYPE.get(key) != null && Registry.BLOCK.get(key) != null, "Missing mod registrations");
            var player = (org.bukkit.entity.Player) sender;
            var sentMods = player.getModList().mods();
            var connectionMods = player.getConnection().getModList();
            require(sentMods.size() == connectionMods.mods().size(), "Player and connection mod counts differ");
            for (var mod : sentMods) {
                var other = connectionMods.mod(mod.key());
                require(other != null && other.properties().size() == mod.properties().size(), "Missing client mod");
                for (var property : mod.properties()) {
                    require(property.value().equals(other.property(property.key()).value()), "Mod property changed");
                }
            }
            int round = Integer.parseInt(args[1]);
            require(grant == null && !player.hasPermission("port263audit.switched")
                    && deniedAttempts == round && permittedCalls == round - 1, "Wrong command permissions or attempt count");
            var marker = new NamespacedKey(this, "guest");
            var data = player.getPersistentDataContainer();
            var integer = org.bukkit.persistence.PersistentDataType.INTEGER;
            if (round == 1) {
                directGuest = player.getUniqueId();
                data.set(marker, integer, 264);
                // The cancelled kick must leave the session usable for the permission round.
                player.kickPlayer("cancel-probe");
            } else {
                require(player.getUniqueId().equals(directGuest) && Integer.valueOf(264).equals(data.get(marker, integer)),
                        "Lost guest identity or PDC during reconnect");
            }
            grant = player.addAttachment(this, "port263audit.switched", true);
            require(player.hasPermission("port263audit.switched"), "Grant was ignored");
            player.updateCommands();
            getLogger().info("DIRECT_COMMAND " + sender.getName() + " round=" + args[1]);
            return true;
        }
        if (ServerRestartFixture.command(this, sender, args)) return true;
        if (timings.handle(this, sender, args)) return true;
        if (args.length == 1 && args[0].equals("run")) {
            if (running) throw new IllegalStateException("Audit is already running");
            running = true;
            results.clear();
            Bukkit.getScheduler().runTask(this, this::verify);
        } else if (args.length == 1 && (args[0].equals("persist") || args[0].equals("verify-persist") || args[0].equals("verify-263"))) {
            if (running) throw new IllegalStateException("Audit is already running");
            running = true;
            results.clear();
            boolean upgrade = args[0].equals("verify-263");
            boolean verify = upgrade || args[0].equals("verify-persist");
            Bukkit.getScheduler().runTask(this, () -> atLoadedSpawn(() -> {
                check(verify ? "persisted-mod-content" : "prepare-persisted-mod-content", () -> persistence(verify, upgrade));
                if (Files.exists(java.nio.file.Path.of("check-patch"))) check("migrated-map-view", () -> {
                    int id = Integer.parseInt(Files.readString(java.nio.file.Path.of("migration-map-id.txt")));
                    var map = Bukkit.getMap(id);
                    require(map != null && map.getId() == id && map == Bukkit.getMap(id)
                            && map.getCenterX() == 0 && map.getCenterZ() == 0 && !map.isLocked()
                            && map.getScale() == org.bukkit.map.MapView.Scale.CLOSEST,
                            "Deserialized MapView changed");
                    var renderer = new org.bukkit.map.MapRenderer() {
                        int starts;
                        @Override public void initialize(org.bukkit.map.MapView view) { if (view == map) starts++; }
                        @Override public void render(org.bukkit.map.MapView view, org.bukkit.map.MapCanvas canvas,
                                org.bukkit.entity.Player player) { }
                    };
                    map.addRenderer(renderer);
                    map.addRenderer(renderer);
                    require(renderer.starts == 1 && map.removeRenderer(renderer) && !map.removeRenderer(renderer),
                            "Duplicate renderer lifecycle");
                });
                if (upgrade) check("fresh-chunk-after-upgrade", () -> verifyNewTerrain(Bukkit.getWorlds().getFirst()));
                check(verify ? "persisted-template-content" : "prepare-persisted-template-content", () -> StructureTemplateProbes.persistence(Bukkit.getWorlds().getFirst(), verify));
                check(verify ? "persisted-raid-pdc" : "prepare-persisted-raid-pdc", () -> RaidPdcProbes.persistence(Bukkit.getWorlds().getFirst(), verify));
                finish();
            }));
        }
        sender.sendMessage("PORT263_AUDIT running=" + running + " results=" + results);
        return true;
    }

    private void verifyUpgradedBiomes(World world, org.bukkit.Location origin, String changed) throws Exception {
        var control = Files.readAllLines(getDataFolder().toPath().resolve("fabric-biomes.txt"));
        int x = origin.getBlockX(), y = origin.getBlockY(), z = origin.getBlockZ();
        require(control.size() == 1 + 13 * 13 * 13 && control.getFirst().equals(x + "," + y + "," + z),
                "Mismatched native control area");
        int index = 1, preserved = 0;
        for (int dy = -6; dy <= 6; dy++) {
            for (int dz = -6; dz <= 6; dz++) {
                for (int dx = -6; dx <= 6; dx++) {
                    var point = origin.clone().add(dx, dy, dz);
                    var expected = control.get(index++);
                    var stored = storedBiome(world, point);
                    var api = world.getBiome(point).getKey().toString();
                    require(expected.equals(stored) && expected.equals(api),
                            "Biome mismatch at " + point + " Fabric=" + expected + " stored=" + stored + " Bukkit=" + api);
                    if (expected.equals(changed)) preserved++;
                }
            }
        }
        require(preserved > 0, "Original 26.3 biome cell disappeared in native 26.4 control: " + changed);
        getLogger().info("UPGRADE_BIOMES_PASS count=2197 preserved=" + preserved);
    }

    private void verifyNewTerrain(World world) {
        var origin = world.getSpawnLocation();
        int x = (origin.getBlockX() >> 4) + 128;
        int z = (origin.getBlockZ() >> 4) + 128;
        require(!world.isChunkGenerated(x, z), "Expected previously untouched chunk");
        var chunk = world.getChunkAt(x, z);
        var block = chunk.getBlock(8, world.getMaxHeight() - 10, 8);
        require(block.isEmpty(), "Unexpected fresh chunk contents");
        block.setType(Material.BRITTLE_ICE, false);
        world.save();
    }

    private void persistence(boolean verify, boolean upgrade) throws Exception {
        var world = Bukkit.getWorlds().getFirst();
        var key = new NamespacedKey("cardboard_port263_fixture", "probe");
        var location = world.getSpawnLocation().add(5, 2, 5);
        var block = location.getBlock();
        var barrel = location.clone().add(0, 6, 0).getBlock();
        var jukebox = location.clone().add(0, 7, 0).getBlock();
        var marker = new NamespacedKey(this, "winter");
        // Keep the biome in a different, already-saved chunk: unrelated fixture
        // block/entity writes must not accidentally make its persistence pass.
        var biomeLocation = world.getSpawnLocation().add(256, 0, 256);
        biomeLocation.setY(world.getMinHeight() + 8);
        world.getChunkAt(biomeLocation);
        getDataFolder().mkdirs();
        var state = getDataFolder().toPath().resolve("persist.json");
        if (!verify) {
            world.save();
            var previous = block.getBlockData().getAsString();
            var previousBiome = world.getBiome(biomeLocation.getBlockX(), biomeLocation.getBlockY(), biomeLocation.getBlockZ());
            var changedBiome = previousBiome == org.bukkit.block.Biome.DESERT ? org.bukkit.block.Biome.FOREST : org.bukkit.block.Biome.DESERT;
            world.setBiome(biomeLocation, changedBiome);
            require(storedBiome(world, biomeLocation).equals(changedBiome.getKey().toString()), "Biome write did not reach native storage");
            block.setBlockData(Registry.BLOCK.get(key).createBlockData(), false);
            var entity = world.spawnEntity(location.clone().add(0, 2, 0), Registry.ENTITY_TYPE.get(key), false);
            entity.setPersistent(true);
            ((org.bukkit.entity.LivingEntity) entity).setRemoveWhenFarAway(false);
            var fixture = Class.forName("org.cardboardpowered.test.Port263Fixture");
            var craft = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack");
            var stack = (ItemStack) craft.getMethod("asBukkitCopy", Class.forName("net.minecraft.world.item.ItemStack"))
                    .invoke(null, fixture.getMethod("createMarkedStack").invoke(null));
            Files.write(getDataFolder().toPath().resolve("persist-item.nbt"), stack.serializeAsBytes());
            require(barrel.isEmpty() && jukebox.isEmpty(), "Persistence fixture needs two empty blocks");
            barrel.setType(Material.BARREL, false);
            var ice = new ItemStack(Material.ICE_BALL, 3);
            var meta = ice.getItemMeta();
            meta.getPersistentDataContainer().set(marker, org.bukkit.persistence.PersistentDataType.INTEGER, 264);
            ice.setItemMeta(meta);
            ((org.bukkit.block.Barrel) barrel.getState()).getInventory().setItem(4, ice);
            jukebox.setType(Material.JUKEBOX, false);
            ((org.bukkit.block.Jukebox) jukebox.getState()).getInventory().setRecord(new ItemStack(Material.MUSIC_DISC_13));
            var frost = world.spawn(location.clone().add(0.5, 3, 0.5), org.bukkit.entity.Frostbite.class);
            frost.setAI(false);
            frost.lockFreezeTicks(true);
            frost.setGravity(false);
            frost.setInvulnerable(true);
            frost.setRemoveWhenFarAway(false);
            frost.setPersistent(true);
            frost.getPersistentDataContainer().set(marker, org.bukkit.persistence.PersistentDataType.INTEGER, 264);
            Files.writeString(state, new GsonBuilder().create().toJson(Map.of("uuid", entity.getUniqueId().toString(), "frost", frost.getUniqueId().toString(), "previous", previous,
                    "previousBiome", previousBiome.getKey().toString(), "changedBiome", changedBiome.getKey().toString())));
            world.save();
        } else {
            var values = new com.google.gson.Gson().fromJson(Files.readString(state), com.google.gson.JsonObject.class);
            if (upgrade) {
                verifyUpgradedBiomes(world, biomeLocation, values.get("changedBiome").getAsString());
            } else {
                require(storedBiome(world, biomeLocation).equals(values.get("changedBiome").getAsString()), "Stored biome did not survive restart");
                require(world.getBiome(biomeLocation).getKey().toString().equals(values.get("changedBiome").getAsString()), "Location biome getter disagrees after restart");
            }
            require(block.getType().getKey().equals(key), "Saved mod block did not survive restart");
            var entity = Bukkit.getEntity(java.util.UUID.fromString(values.get("uuid").getAsString()));
            require(entity != null && entity.isValid() && entity.getType().getKey().equals(key), "Saved mod entity did not survive restart");
            var item = ItemStack.deserializeBytes(Files.readAllBytes(getDataFolder().toPath().resolve("persist-item.nbt")));
            var craft = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack");
            var restored = craft.getMethod("asNMSCopy", ItemStack.class).invoke(null, item);
            require(Class.forName("org.cardboardpowered.test.Port263Fixture")
                    .getMethod("readMarker", Class.forName("net.minecraft.world.item.ItemStack")).invoke(null, restored).equals(1729),
                    "Saved custom component did not survive restart");
            if (upgrade) {
                require(!values.has("frost"), "Upgrade must read a 26.3 save");
                Files.writeString(getDataFolder().toPath().resolve("upgraded-from-263"), "26.3");
            } else {
                var frost = Bukkit.getEntity(java.util.UUID.fromString(values.get("frost").getAsString()));
                require(frost instanceof org.bukkit.entity.Frostbite && frost.isValid() && frost.isFreezeTickingLocked()
                        && frost.getEntitySpawnReason() == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM
                        && Integer.valueOf(264).equals(frost.getPersistentDataContainer().get(marker, org.bukkit.persistence.PersistentDataType.INTEGER)),
                        "Saved Frostbite invalid after restart: " + (frost == null ? "missing" :
                            frost.getType() + " valid=" + frost.isValid() + " reason=" + frost.getEntitySpawnReason()
                            + " locked=" + frost.isFreezeTickingLocked()));
                var ice = ((org.bukkit.block.Barrel) barrel.getState()).getInventory().getItem(4);
                require(ice != null && ice.getType() == Material.ICE_BALL && ice.getAmount() == 3
                        && Integer.valueOf(264).equals(ice.getItemMeta().getPersistentDataContainer().get(marker, org.bukkit.persistence.PersistentDataType.INTEGER)),
                        "Saved ice balls lost their count or plugin data");
                var disc = ((org.bukkit.block.Jukebox) jukebox.getState()).getInventory().getRecord();
                require(disc != null && disc.getType() == Material.MUSIC_DISC_13, "Jukebox record did not persist");
                frost.remove();
                jukebox.setType(Material.AIR, false);
                barrel.setType(Material.AIR, false);
                if (Files.exists(getDataFolder().toPath().resolve("upgraded-from-263"))) {
                    var origin = world.getSpawnLocation();
                    var chunk = world.getChunkAt((origin.getBlockX() >> 4) + 128, (origin.getBlockZ() >> 4) + 128);
                    require(chunk.getBlock(8, world.getMaxHeight() - 10, 8).getType() == Material.BRITTLE_ICE,
                            "Fresh 26.4 chunk did not survive restart");
                }
            }
            entity.remove();
            block.setBlockData(Bukkit.createBlockData(values.get("previous").getAsString()), false);
            world.setBiome(biomeLocation, Registry.BIOME.get(NamespacedKey.fromString(values.get("previousBiome").getAsString())));
            world.save();
        }
    }

    private void verify() {
        World world = Bukkit.getWorlds().getFirst();
        atLoadedSpawn(() -> verifyLoaded(world));
    }

    private void atLoadedSpawn(Runnable action) {
        World world = Bukkit.getWorlds().getFirst();
        anchorWorld = world;
        var anchor = world.getSpawnLocation();
        anchorX = anchor.getBlockX() >> 4;
        anchorZ = anchor.getBlockZ() >> 4;
        world.addPluginChunkTicket(anchorX, anchorZ, this);
        // Entity tracking begins on a later tick after terrain reaches FULL.
        // Paper 249 also returns an initially invalid entity in an unloaded chunk.
        Bukkit.getScheduler().runTaskLater(this, action, 20);
    }

    private void verifyLoaded(World world) {
        check("paper-position-flags", () -> {
            var start = world.getSpawnLocation().add(2.5, 6, 2.5);
            var stand = world.spawn(start, org.bukkit.entity.ArmorStand.class);
            var requested = start.clone().add(0.5, 1, -0.5);
            var redirected = start.clone().add(1, 2, 1);
            class Redirect implements org.bukkit.event.Listener {
                int calls;
                @org.bukkit.event.EventHandler public void move(org.bukkit.event.entity.EntityTeleportEvent event) {
                    if (!event.getEntity().getUniqueId().equals(stand.getUniqueId())) return;
                    calls++;
                    require(event.getTo().distanceSquared(requested) < 1e-10, "Relative event destination");
                    event.setTo(redirected);
                }
            }
            var listener = new Redirect();
            Bukkit.getPluginManager().registerEvents(listener, this);
            try {
                require(stand.teleport(requested, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN,
                        io.papermc.paper.entity.TeleportFlag.Relative.POSITION_X,
                        io.papermc.paper.entity.TeleportFlag.Relative.POSITION_Z), "Relative teleport failed");
                require(listener.calls == 1 && stand.getLocation().distanceSquared(redirected) < 1e-10,
                        "Wrong final position after Bukkit redirection");
            } finally {
                org.bukkit.event.HandlerList.unregisterAll(listener);
                stand.remove();
            }
        });
        check("server-payload-codecs", () -> Class.forName("org.cardboardpowered.test.PayloadProbe")
                .getMethod("verify").invoke(null));
        check("absent-chunk-query", () -> {
            require(!world.isChunkGenerated(1_000_001, 1_000_001), "Absent chunk reported generated");
            require(!world.loadChunk(1_000_001, 1_000_001, false), "Missing chunk loaded without generation");
            require(!world.isChunkLoaded(1_000_001, 1_000_001), "Failed load left a loaded chunk");
        });
        check("sign-builder-value-isolation", () -> {
            var builder = SignText.signText().line(0, Component.text("first"));
            var first = builder.build();
            var item = new ItemStack(Material.OAK_SIGN);
            item.setData(DataComponentTypes.SIGN_TEXT_FRONT, first);
            builder.line(0, Component.text("second"));
            require(first.lines().getFirst().equals(Component.text("first")), "Reusing builder mutated its built value");
            require(item.getData(DataComponentTypes.SIGN_TEXT_FRONT).lines().getFirst().equals(Component.text("first")),
                    "Reusing builder changed an existing item component");
        });
        check("sign-to-builder-isolation", () -> {
            var original = SignText.signText(List.of(Component.text("original")));
            var builder = original.toBuilder();
            var copy = builder.build();
            builder.line(0, Component.text("later"));
            require(copy.lines().getFirst().equals(Component.text("original")), "Builder alias changed a previous copy");
            require(original.lines().getFirst().equals(Component.text("original")), "Builder alias changed source");
        });
        check("fuel-and-compost-values", () -> {
            require(org.bukkit.inventory.ItemType.COAL.isFuel() && org.bukkit.inventory.ItemType.COAL.getBurnDuration() == 1600,
                    "Coal burn duration changed");
            require(org.bukkit.inventory.ItemType.BREAD.isCompostable()
                    && Math.abs(org.bukkit.inventory.ItemType.BREAD.getCompostChance() - 0.85F) < 0.001F,
                    "Bread compost probability changed");
        });
        check("public-api-provider-factories", () -> {
            require(io.papermc.paper.datacomponent.item.attribute.AttributeModifierDisplay.hidden() != null, "Hidden display factory missing");
            require(io.papermc.paper.datacomponent.item.attribute.AttributeModifierDisplay.reset() != null, "Default display factory missing");
            require(io.papermc.paper.datacomponent.item.attribute.AttributeModifierDisplay.override(Component.text("override")) != null,
                    "Display text factory missing");
            require(io.papermc.paper.datacomponent.item.blocksattacks.DamageReduction.damageReduction().build() != null,
                    "Damage reduction factory missing");
            require(io.papermc.paper.datacomponent.item.blocksattacks.ItemDamageFunction.itemDamageFunction().build() != null,
                    "Item damage factory missing");
            require(io.papermc.paper.datacomponent.item.consumable.ConsumeEffect.clearAllStatusEffects() != null,
                    "Consume effect factory missing");
            require(io.papermc.paper.datacomponent.item.Consumable.consumable().build() != null, "Consumable factory missing");
            require(io.papermc.paper.block.bed.BedEnterProblem.NOT_SAFE.errorMessage() != null, "Bed problem factory missing");
            require(org.bukkit.entity.EntityType.PIG.requiredFeatures().contains(org.bukkit.FeatureFlag.VANILLA),
                    "Feature flag provider missing");
        });
        NamespacedKey modKey = new NamespacedKey("cardboard_port263_fixture", "probe");
        boolean fixtureInstalled;
        try {
            Class.forName("org.cardboardpowered.test.Port263Fixture");
            fixtureInstalled = true;
        } catch (ClassNotFoundException absent) {
            fixtureInstalled = false;
        }
        if (fixtureInstalled) {
            check("item-only-namespace-isolation", () -> {
                var key = new NamespacedKey("minecraft_fixture", "dirt");
                var type = Registry.ITEM.get(key);
                require(type != null, "Mod item-only type is missing");
                var stack = type.createItemStack();
                var material = stack.getType();
                require(material != Material.DIRT && material.getKey().equals(key), "Mod dirt aliases vanilla dirt");
                require(material.asItemType() == type && material.asBlockType() == null && material.isItem() && !material.isBlock(),
                        "Item-only Material was treated as a block");
                require(material.getMaxStackSize() == 16 && material.asItemType().getMaxStackSize() == 16,
                        "Mod stack-size properties were replaced with vanilla defaults");
                require(material.getMaxDurability() == 0, "Item without MAX_DAMAGE must have zero durability");
                var modded = (Map<?, ?>) Class.forName("org.cardboardpowered.impl.util.CardboardMagicNumbers")
                        .getMethod("getModdedMaterials").invoke(null);
                require(modded.get("MINECRAFT_FIXTURE_DIRT") == material, "Mod namespace was excluded from material enumeration");
                require(ItemStack.deserializeBytes(stack.serializeAsBytes()).getType() == material,
                        "Item-only namespace changed in byte round-trip");
            });
            check("custom-entity-spawn-wrapper", () -> {
                var type = Registry.ENTITY_TYPE.get(modKey);
                require(type != null, "Registered mod entity is absent from Bukkit registry");
                require(Registry.ENTITY_TYPE.stream().anyMatch(value -> value == type)
                        && Registry.ENTITY_TYPE.keyStream().anyMatch(modKey::equals), "Mod entity registry iteration is inconsistent");
                var entity = world.spawnEntity(world.getSpawnLocation().add(2, 2, 2), type);
                try {
                    require(entity.getType() == type, "Custom entity wrapper type=" + entity.getType() + ", expected=" + type);
                    require(entity.isValid(), "Spawned custom entity is not valid; dead=" + entity.isDead());
                    require(Bukkit.getEntity(entity.getUniqueId()) == entity, "Custom entity Bukkit lookup is inconsistent");
                } finally {
                    entity.remove();
                }
            });
            check("custom-block-item-registry", () -> {
                var block = Registry.BLOCK.get(modKey);
                var item = Registry.ITEM.get(modKey);
                require(block != null && item != null, "Mod block or item is absent from Bukkit registry");
                var stack = item.createItemStack();
                require(stack.getType().getKey().equals(modKey), "Mod item became a vanilla material");
                require(Registry.MATERIAL.get(modKey) == stack.getType()
                        && stack.getType().asItemType() == item && stack.getType().asBlockType() == block,
                        "Mod Material and ItemType/BlockType lookup disagree");
                var target = world.getSpawnLocation().add(3, 2, 3).getBlock();
                var previous = target.getBlockData();
                try {
                    target.setBlockData(block.createBlockData(), false);
                    require(target.getBlockData().getMaterial().getKey().equals(modKey), "Mod block lost its material");
                } finally {
                    target.setBlockData(previous, false);
                }
            });
            check("custom-component-meta-and-bytes", () -> {
                var fixture = Class.forName("org.cardboardpowered.test.Port263Fixture");
                var nativeStackClass = Class.forName("net.minecraft.world.item.ItemStack");
                var craft = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack");
                var nativeStack = fixture.getMethod("createMarkedStack").invoke(null);
                var stack = (ItemStack) craft.getMethod("asBukkitCopy", nativeStackClass).invoke(null, nativeStack);
                stack.editMeta(meta -> meta.displayName(Component.text("API edit")));
                stack = ItemStack.deserializeBytes(stack.serializeAsBytes());
                var restored = craft.getMethod("asNMSCopy", ItemStack.class).invoke(null, stack);
                require(fixture.getMethod("readMarker", nativeStackClass).invoke(null, restored).equals(1729),
                        "Unknown mod component was lost during metadata/byte round-trip");
            });
        } else {
            results.put("custom-mod", "SKIP: independent Fabric fixture not installed");
        }
        if (fixtureInstalled) {
            verifyWorldAccessors(world);
            WinterProbes.verify(world, this, (name, action) -> check(name, action::run));
            WinterProbes.verifyNative(world, this, (name, action) -> check(name, action::run));
            WorldRayTraceProbes.verify(world, this, (name, action) -> check(name, action::run));
            ItemDropProbes.verify(world, this, (name, action) -> check(name, action::run));
            TreeProbes.verify(world, this, (name, action) -> check(name, action::run));
            ExplosionProbes.verify(world, this, (name, action) -> check(name, action::run));
            ExplosionProbes.verifyNative(world, this, (name, action) -> check(name, action::run));
            WorldSearchProbes.verify(world, this, (name, action) -> check(name, action::run));
            StructureTemplateProbes.verify(world, this, (name, action) -> check(name, action::run));
            StructureTemplateProbes.verifySpawnEvents(world, this, (name, action) -> check(name, action::run));
            StructureTemplateProbes.verifyNative(world, (name, action) -> check(name, action::run));
            RaidPdcProbes.verify(world, (name, action) -> check(name, action::run));
            RaidPdcProbes.verifyNative(world, (name, action) -> check(name, action::run));
            WorldSettingsProbes.verify(world, this, (name, action) -> check(name, action::run));
            WorldSettingsProbes.verifyNative(world, (name, action) -> check(name, action::run));
            WorldEffectsProbes.verify(world, (name, action) -> check(name, action::run));
            PlayerStateProbes.verify(world, (name, action) -> check(name, action::run));
            ServerAliasProbes.verify((name, action) -> check(name, action::run));
            ServerAliasProbes.verifyNative((name, action) -> check(name, action::run));
            BrigadierArgumentProbes.verify(world, (name, action) -> check(name, action::run));
            DialogCallbackProbes.verify((name, action) -> check(name, action::run));
            verifyWorldQueries(world);
            BrigadierArgumentProbes.verifyMessages(world, this, (name, action) -> check(name, action::run),
                    () -> DialogCallbackProbes.verifyTick(this, (name, action) -> check(name, action::run),
                            () -> verifyDragon(this::verifyRecipes)));
        } else {
            verifyRecipes();
        }
    }

    private Object nativeWorld(World world) throws Exception {
        return world.getClass().getMethod("getHandle").invoke(world);
    }

    private String storedBiome(World world, org.bukkit.Location location) throws Exception {
        return (String) Class.forName("org.cardboardpowered.test.Port263Fixture")
                .getMethod("storedBiome", Class.forName("net.minecraft.server.level.ServerLevel"), int.class, int.class, int.class)
                .invoke(null, nativeWorld(world), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    private void verifyWorldAccessors(World world) {
        check("location-world-getters-and-snapshots", () -> {
            world.addPluginChunkTicket(-2, -2, this);
            var location = new org.bukkit.Location(world, -17.25, world.getMinHeight() + 10.75, -16.25);
            var block = location.getBlock();
            var previous = block.getBlockData();
            try {
                require(world.getBiome(location) == world.getBiome(-18, location.getBlockY(), -17), "Location biome did not use floored coordinates");
                require(world.getBiome(location).getKey().toString().equals(storedBiome(world, location)), "Biome getter differs from native storage");
                block.setBlockData(Bukkit.createBlockData("minecraft:oak_log[axis=x]"), false);
                var snapshot = world.getBlockState(location);
                require(snapshot != null && snapshot.getLocation().equals(block.getLocation()), "Location block state is missing or at wrong coordinates");
                require(snapshot.getBlockData().equals(block.getBlockData()), "Block state lost native block properties");
                block.setType(Material.STONE, false);
                require(snapshot.getType() == Material.OAK_LOG && world.getBlockState(location).getType() == Material.STONE,
                        "Block state did not preserve snapshot semantics");
            } finally {
                block.setBlockData(previous, false);
                world.removePluginChunkTicket(-2, -2, this);
            }
        });
        check("biome-cell-column-and-height-boundaries", () -> {
            world.addPluginChunkTicket(-2, -2, this);
            int x = -28, z = -28;
            var column = new java.util.ArrayList<org.bukkit.block.Biome>();
            for (int y = world.getMinHeight(); y < world.getMaxHeight(); y++) column.add(world.getBiome(x, y, z));
            var location = new org.bukkit.Location(world, x, world.getMinHeight() + 9, z);
            var neighbors = java.util.List.of(location.clone().add(1, 0, 0), location.clone().add(-1, 0, 0),
                    location.clone().add(0, 1, 0), location.clone().add(0, -1, 0), location.clone().add(0, 0, 1),
                    location.clone().add(0, 0, -1), location.clone().add(3, 2, 3));
            var neighborBiomes = new java.util.ArrayList<String>();
            for (var neighbor : neighbors) neighborBiomes.add(storedBiome(world, neighbor));
            try {
                var changed = world.getBiome(x, location.getBlockY(), z) == org.bukkit.block.Biome.DESERT
                        ? org.bukkit.block.Biome.FOREST : org.bukkit.block.Biome.DESERT;
                world.setBiome(location, changed);
                require(storedBiome(world, location).equals(changed.getKey().toString()), "Location setter did not change stored biome");
                for (int i = 0; i < neighbors.size(); i++) require(storedBiome(world, neighbors.get(i)).equals(neighborBiomes.get(i)), "Biome update changed adjacent block " + i);
                world.setBiome(x, location.getBlockY(), z, org.bukkit.block.Biome.SWAMP);
                require(storedBiome(world, location).equals("minecraft:swamp"), "Coordinate biome setter is missing");
                location.getBlock().setBiome(changed);
                require(storedBiome(world, location).equals(changed.getKey().toString()), "Block biome setter is missing");
                world.setBiome(x, world.getMinHeight() - 100, z, changed);
                world.setBiome(x, world.getMaxHeight() + 100, z, changed);
                require(storedBiome(world, new org.bukkit.Location(world, x, world.getMinHeight(), z)).equals(changed.getKey().toString()), "Lower biome height was not clamped");
                require(storedBiome(world, new org.bukkit.Location(world, x, world.getMaxHeight() - 1, z)).equals(changed.getKey().toString()), "Upper biome height was not clamped");
                world.setBiome(x, z, changed);
                for (int y = world.getMinHeight(); y < world.getMaxHeight(); y++)
                    require(storedBiome(world, new org.bukkit.Location(world, x, y, z)).equals(changed.getKey().toString()), "Column setter missed biome at y=" + y);
                expectIllegal(() -> world.setBiome(location, org.bukkit.block.Biome.CUSTOM));
                expectIllegal(() -> world.setBiome(x, location.getBlockY(), z, org.bukkit.block.Biome.CUSTOM));
            } finally {
                for (int y = world.getMinHeight(), i = 0; y < world.getMaxHeight(); y++, i++) world.setBiome(x, y, z, column.get(i));
                world.removePluginChunkTicket(-2, -2, this);
            }
        });
        check("biome-setter-does-not-load-chunks", () -> {
            int chunk = 1_000_002;
            require(!world.isChunkLoaded(chunk, chunk), "Biome fixture chunk was already loaded");
            world.setBiome(chunk << 4, world.getMinHeight(), chunk << 4, org.bukkit.block.Biome.DESERT);
            require(!world.isChunkLoaded(chunk, chunk), "Biome setter loaded a missing chunk");
            require(!world.isChunkGenerated(chunk, chunk), "Biome setter generated a missing chunk");
        });
    }

    private void verifyWorldQueries(World world) {
        check("structure-locate-overloads", () -> {
            var fixture = Class.forName("org.cardboardpowered.test.Port263Fixture");
            var level = Class.forName("net.minecraft.server.level.ServerLevel");
            var origin = world.getSpawnLocation();
            var expected = (int[]) fixture.getMethod("nearestVillage", level, int.class, int.class, int.class)
                    .invoke(null, nativeWorld(world), origin.getBlockX(), origin.getBlockY(), origin.getBlockZ());
            var result = world.locateNearestStructure(origin, org.bukkit.generator.structure.Structure.VILLAGE_PLAINS, 32, false);
            require(result != null, "Structure API did not locate native village");
            require(result.getStructure().equals(org.bukkit.generator.structure.Structure.VILLAGE_PLAINS), "Wrong structure variant");
            require(result.getLocation().getBlockX() == expected[0] && result.getLocation().getBlockZ() == expected[2], "Native and Bukkit locations disagree");
            var byType = world.locateNearestStructure(origin, org.bukkit.generator.structure.StructureType.JIGSAW, 32, false);
            require(byType != null && byType.getLocation().equals(result.getLocation()), "Structure type overload disagrees");
            require(result.getLocation().equals(world.locateNearestStructure(origin, org.bukkit.StructureType.VILLAGE, 32, false)), "Legacy village mapping disagrees");
            require(world.locateNearestStructure(origin, org.bukkit.StructureType.MINESHAFT, 0, false) == null, "Flat fixture unexpectedly has mineshafts");
            var changed = result.getLocation(); changed.setX(0);
            require(result.getLocation().getBlockX() == expected[0], "Search result location aliases mutable caller state");
            expectIllegal(() -> world.locateNearestStructure(origin, org.bukkit.generator.structure.Structure.VILLAGE_PLAINS, -1, false));
        });
        check("structure-presence-key", () -> {
            var origin = world.getSpawnLocation();
            var fixture = Class.forName("org.cardboardpowered.test.Port263Fixture");
            var expected = (boolean) fixture.getMethod("hasVillageAt", Class.forName("net.minecraft.server.level.ServerLevel"), int.class, int.class, int.class)
                    .invoke(null, nativeWorld(world), origin.getBlockX(), origin.getBlockY(), origin.getBlockZ());
            require(world.hasStructureAt(origin, org.bukkit.generator.structure.Structure.VILLAGE_PLAINS) == expected, "Structure presence differs from native manager");
        });
        check("raid-enumeration-id-radius", () -> {
            var fixture = Class.forName("org.cardboardpowered.test.Port263Fixture");
            var install = fixture.getMethod("installRaidProbe", Class.forName("net.minecraft.server.level.ServerLevel"), int.class, int.class, int.class, boolean.class);
            var origin = world.getSpawnLocation();
            try (var ignored = (AutoCloseable) install.invoke(null, nativeWorld(world), origin.getBlockX(), origin.getBlockY(), origin.getBlockZ(), false)) {
                var near = world.getRaid(941263);
                require(near != null && near.getId() == 941263, "Native raid ID lookup is missing");
                require(world.getRaids().contains(near), "Native raid is absent from enumeration");
                require(near.equals(world.locateNearestRaid(origin, 6)), "Nearest active raid differs");
                require(world.locateNearestRaid(origin, 3) == null, "Out-of-radius raid was returned");
            }
            try (var ignored = (AutoCloseable) install.invoke(null, nativeWorld(world), origin.getBlockX(), origin.getBlockY(), origin.getBlockZ(), true)) {
                var far = world.locateNearestRaid(origin, 60_000);
                require(far != null && far.getId() == 941264, "Squared raid radius overflowed");
            }
            require(world.getRaid(941263) == null && world.getRaid(941264) == null, "Raid fixture leaked state");
            expectIllegal(() -> world.locateNearestRaid(origin, -1));
        });
    }

    private void verifyDragon(Runnable continuation) {
        World end = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.THE_END).findFirst().orElseThrow();
        Object[] state;
        int[] position = null;
        Class<?> fixture;
        Class<?> level;
        Object nativeEnd;
        try {
            require(end.getEnderDragonBattle() != null, "End world exposes no native dragon battle");
            fixture = Class.forName("org.cardboardpowered.test.Port263Fixture");
            level = Class.forName("net.minecraft.server.level.ServerLevel");
            nativeEnd = nativeWorld(end);
            position = (int[]) fixture.getMethod("healingCrystalPosition", level).invoke(null, nativeEnd);
            end.addPluginChunkTicket(position[0] >> 4, position[2] >> 4, this);
            state = (Object[]) fixture.getMethod("prepareDragonProbe", level).invoke(null, nativeEnd);
        } catch (Throwable failure) {
            if (position != null) end.removePluginChunkTicket(position[0] >> 4, position[2] >> 4, this);
            check("dragon-battle-native-state", () -> { throw new AssertionError("Dragon probe setup", failure); });
            continuation.run();
            return;
        }
        final int[] anchor = position;
        Bukkit.getScheduler().runTaskLater(this, () -> {
            check("dragon-battle-native-state", () -> {
                try {
                    var battle = end.getEnderDragonBattle();
                    require(battle.getBossBar() != null, "Native dragon boss bar is missing");
                    boolean killed = battle.hasBeenPreviouslyKilled();
                    battle.setPreviouslyKilled(!killed);
                    require(battle.hasBeenPreviouslyKilled() != killed, "Dragon history setter did nothing");
                    battle.setPreviouslyKilled(killed);
                    require(battle.getRespawnPhase() == org.bukkit.boss.DragonBattle.RespawnPhase.NONE, "Unexpected initial respawn phase");
                    require(!battle.setRespawnPhase(org.bukkit.boss.DragonBattle.RespawnPhase.START), "Phase setter succeeded without active respawn");
                    expectIllegal(() -> battle.setRespawnPhase(org.bukkit.boss.DragonBattle.RespawnPhase.NONE));
                    if (battle.getEndPortalLocation() == null) require(battle.generateEndPortal(false), "Portal generation did nothing");
                    require(battle.getEndPortalLocation() != null && !battle.generateEndPortal(false), "Portal getter/idempotence is broken");
                    var crystal = (org.bukkit.entity.EnderCrystal) Bukkit.getEntity((java.util.UUID) state[1]);
                    require(crystal != null && crystal.isValid(), "Probe crystal did not enter entity tracking");
                    var healers = battle.getHealingCrystals();
                    require(healers.contains(crystal), "Live spike crystal is absent from healing snapshot");
                    try { healers.clear(); throw new AssertionError("Mutable healing snapshot"); } catch (UnsupportedOperationException expected) { }
                    battle.resetCrystals();
                    require(crystal.getBeamTarget() == null && !crystal.isInvulnerable(), "Crystal reset did not reach native entity");
                    int gateways = battle.getGatewayCount();
                    require(gateways >= 0 && gateways <= 20, "Invalid gateway count");
                    require(battle.spawnNewGateway() == (gateways < 20), "Native gateway spawn result differs");
                    require(battle.getGatewayCount() == Math.min(20, gateways + 1), "Gateway count did not advance");
                    var customGateway = new org.bukkit.Location(end, 24, 80, 24);
                    customGateway.getBlock().setType(Material.AIR, false);
                    battle.spawnNewGateway(customGateway);
                    require(customGateway.getBlock().getType() == Material.END_GATEWAY, "Custom-position gateway was not placed");
                    fixture.getMethod("readyDragonRespawn", level).invoke(null, nativeEnd);
                    require(battle.initiateRespawn(List.of(crystal)), "Crystal respawn was not initiated");
                    var respawn = battle.getRespawnCrystals();
                    require(respawn.contains(crystal), "EntityReference crystal did not resolve");
                    try { respawn.clear(); throw new AssertionError("Mutable respawn snapshot"); } catch (UnsupportedOperationException expected) { }
                    crystal.remove();
                    require(!battle.getRespawnCrystals().contains(crystal), "Removed crystal remained in live lookup");
                    fixture.getMethod("readyDragonRespawn", level).invoke(null, nativeEnd);
                    require(battle.initiateRespawn((java.util.Collection<org.bukkit.entity.EnderCrystal>) null), "Empty-crystal respawn was not initiated");
                    require(battle.getRespawnCrystals().isEmpty(), "Empty-crystal respawn invented crystals");
                    require(battle.setRespawnPhase(org.bukkit.boss.DragonBattle.RespawnPhase.PREPARING_TO_SUMMON_PILLARS)
                            && battle.getRespawnPhase() == org.bukkit.boss.DragonBattle.RespawnPhase.PREPARING_TO_SUMMON_PILLARS, "Native respawn phase did not change");
                } finally {
                    try { fixture.getMethod("cleanupDragonProbe", level, Object[].class).invoke(null, nativeEnd, state); }
                    finally { end.removePluginChunkTicket(anchor[0] >> 4, anchor[2] >> 4, this); }
                }
            });
            continuation.run();
        }, 20);
    }

    private static void expectIllegal(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid API argument was accepted");
    }

    private void verifyRecipes() {
        var original = Bukkit.getRecipe(NamespacedKey.minecraft("oak_planks"));
        var customKey = new NamespacedKey(this, "reset_probe");
        check("recipe-reset-start", () -> {
            require(original != null, "Vanilla reference recipe is missing");
            Bukkit.removeRecipe(NamespacedKey.minecraft("oak_planks"));
            var recipe = new ShapelessRecipe(customKey, new ItemStack(Material.DIAMOND)).addIngredient(Material.DIRT);
            require(Bukkit.addRecipe(recipe), "Could not add probe recipe");
            reloadEvents = 0;
            Bukkit.resetRecipes();
        });
        waitForReset(original, customKey, 0);
    }

    private void waitForReset(org.bukkit.inventory.Recipe original, NamespacedKey customKey, int attempt) {
        if (Bukkit.getRecipe(NamespacedKey.minecraft("oak_planks")) == null || Bukkit.getRecipe(customKey) != null || reloadEvents == 0) {
            if (attempt < 100) {
                Bukkit.getScheduler().runTaskLater(this, () -> waitForReset(original, customKey, attempt + 1), 2);
                return;
            }
        }
        check("recipe-reset-restores-defaults", () -> {
            require(Bukkit.getRecipe(NamespacedKey.minecraft("oak_planks")) != null, "resetRecipes did not restore vanilla recipe");
            require(Bukkit.getRecipe(customKey) == null, "resetRecipes retained the plugin recipe");
            require(reloadEvents == 1, "Expected one PLUGIN resource reload event, got " + reloadEvents);
        });
        // Leave the disposable server useful even when testing the old defect.
        if (original != null && Bukkit.getRecipe(NamespacedKey.minecraft("oak_planks")) == null) Bukkit.addRecipe(original);
        Bukkit.removeRecipe(customKey);
        CompletableFuture.supplyAsync(() -> worldQuery()).whenComplete((value, failure) ->
                Bukkit.getScheduler().runTask(this, () -> {
            check("async-legacy-chunk-query", () -> {
                if (failure != null) throw new AssertionError("Async query failed", failure);
                require(!value, "Async query reported missing terrain as generated");
            });
            finish();
        }));
    }

    private boolean worldQuery() {
        return Bukkit.getWorlds().getFirst().isChunkGenerated(1_000_001, 1_000_001);
    }

    private void check(String name, Checked task) {
        try {
            task.run();
            results.put(name, "PASS");
            getLogger().info("PORT263_AUDIT_PASS " + name);
        } catch (Throwable failure) {
            results.put(name, "FAIL: " + failure);
            getLogger().log(java.util.logging.Level.SEVERE, "PORT263_AUDIT_FAIL " + name, failure);
        }
    }

    private void finish() {
        running = false;
        if (anchorWorld != null) {
            anchorWorld.removePluginChunkTicket(anchorX, anchorZ, this);
            anchorWorld = null;
        }
        try {
            getDataFolder().mkdirs();
            Files.writeString(getDataFolder().toPath().resolve("results.json"), new GsonBuilder().setPrettyPrinting().create().toJson(results));
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        }
        getLogger().info("PORT263_AUDIT_FINISHED " + results);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @FunctionalInterface
    interface Checked { void run() throws Exception; }
}

