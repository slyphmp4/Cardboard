package org.cardboardpowered.test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Pig;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Shared public settings contracts with native behavior oracles on disposable worlds. */
final class WorldSettingsProbes {
    static void verify(World world, Plugin plugin, BiConsumer<String, WorldRayTraceProbes.Checked> check) {
        check.accept("world-day-clock-and-game-age", () -> {
            long full = world.getFullTime(), age = world.getGameTime();
            try {
                world.setFullTime(49_234L);
                require(world.getFullTime() == 49_234L && world.getTime() == 1_234L, "Wrong relative clock time");
                world.setTime(1_000L);
                require(world.getFullTime() == 73_000L && world.getTime() == 1_000L, "Day rollover failed");
                require(world.getGameTime() == age, "Clock edit changed game age");
                var clock = world.getDefaultClock();
                require(clock != null && world.getFullTime(clock) == world.getFullTime(), "Default clock mismatch");
                invalid(() -> world.setFullTime(-1L));
                require(world.getFullTime() == 73_000L, "Negative time changed the clock");
            } finally { world.setFullTime(full); }
        });
        check.accept("world-weather-clear-duration-and-thunder", () -> {
            boolean rain = world.hasStorm(), thunder = world.isThundering();
            int clearTime = world.getClearWeatherDuration(), rainTime = world.getWeatherDuration();
            int thunderTime = world.getThunderDuration();
            try {
                world.setStorm(false);
                world.setThundering(false);
                world.setClearWeatherDuration(127);
                require(world.isClearWeather() && world.getClearWeatherDuration() == 127, "Clear time was lost");
                world.setThundering(true);
                require(!world.isClearWeather() && world.getClearWeatherDuration() == 0, "Thunder reported clear");
            } finally {
                world.setStorm(rain);
                world.setThundering(thunder);
                world.setWeatherDuration(rainTime);
                world.setThunderDuration(thunderTime);
                world.setClearWeatherDuration(clearTime);
            }
        });
        check.accept("world-force-load-and-chunk-alias", () -> {
            var chunk = world.getSpawnLocation().getChunk();
            int x = chunk.getX(), z = chunk.getZ();
            boolean original = world.isChunkForceLoaded(x, z);
            try {
                world.setChunkForceLoaded(x, z, true);
                require(chunk.isForceLoaded() && world.getForceLoadedChunks().stream()
                        .anyMatch(c -> c.getX() == x && c.getZ() == z), "Force-load did not reach the native ticket set");
                chunk.setForceLoaded(false);
                require(!world.isChunkForceLoaded(x, z), "Chunk alias did not remove the forced ticket");
            } finally { world.setChunkForceLoaded(x, z, original); }
        });
        check.accept("world-computed-biome-and-fluid", () -> {
            var spawn = world.getSpawnLocation();
            int x = spawn.getBlockX(), y = world.getMaxHeight() - 3, z = spawn.getBlockZ();
            var block = world.getBlockAt(x, y, z);
            var original = block.getBlockData();
            try {
                require(world.getComputedBiome(x, y, z) != null, "Computed biome missing");
                block.setType(Material.WATER, false);
                var water = world.getFluidData(x, y, z);
                require(water.isSource() && water.getLevel() == 8, "Missing water source");
                block.setType(Material.AIR, false);
                require(world.getFluidData(x, y, z).getLevel() == 0, "Stale fluid");
            } finally { block.setBlockData(original, false); }
        });
        check.accept("world-persistent-data-isolation", () -> {
            var other = Bukkit.getWorlds().stream().filter(w -> !w.equals(world)).findFirst().orElseThrow();
            var key = new org.bukkit.NamespacedKey(plugin, "world_probe");
            var type = org.bukkit.persistence.PersistentDataType.STRING;
            var data = world.getPersistentDataContainer();
            require(!data.has(key) && !other.getPersistentDataContainer().has(key), "Previous data leaked");
            try {
                data.set(key, type, "overworld");
                require("overworld".equals(world.getPersistentDataContainer().get(key, type))
                        && !other.getPersistentDataContainer().has(key), "World data not isolated");
            } finally { data.remove(key); }
        });
        check.accept("world-dimension-properties", () -> {
            World nether = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NETHER)
                    .findFirst().orElseThrow();
            require(world.hasSkyLight() && !world.hasCeiling() && world.getCoordinateScale() == 1.0, "Overworld geometry");
            require(!nether.hasSkyLight() && nether.hasCeiling() && nether.getCoordinateScale() == 8.0, "Nether geometry");
            require(!world.isRespawnAnchorWorks() && nether.isRespawnAnchorWorks(), "Respawn anchor dimensions");
            require(!nether.isBedWorks() && !nether.isNatural(), "Nether reported overworld settings");
            require(world.getInfiniburn().contains(Material.NETHERRACK), "Missing infinite-burning blocks");
        });
        check.accept("world-pvp-rule-roundtrip-and-isolation", () -> {
            World other = Bukkit.getWorlds().stream().filter(w -> !w.equals(world)).findFirst().orElseThrow();
            boolean original = world.getPVP(), otherPvp = other.getPVP();
            try {
                world.setPVP(!original);
                require(world.getPVP() != original && world.getGameRuleValue(org.bukkit.GameRules.PVP) != original,
                        "PvP setter did not reach the world rule");
                require(other.getPVP() == otherPvp, "World PvP setting leaked");
                require(world.setGameRuleValue("pvp", Boolean.toString(original)) && world.getPVP() == original,
                        "Serialized PvP rule failed");
                require(!world.setGameRuleValue("cardboardMissingRule", "true"), "Unknown game rule accepted");
            } finally { world.setPVP(original); }
        });
        check.accept("world-pvp-cancel-and-rewrite", () -> {
            boolean original = world.getPVP();
            class RuleListener implements Listener {
                int calls;
                @EventHandler public void onChange(io.papermc.paper.event.world.WorldGameRuleChangeEvent event) {
                    if (event.getWorld() != world) return;
                    if (++calls == 1) event.setCancelled(true);
                    else event.setValue(Boolean.toString(original));
                }
            }
            var listener = new RuleListener();
            Bukkit.getPluginManager().registerEvents(listener, plugin);
            try {
                world.setPVP(!original);
                require(listener.calls == 1 && world.getPVP() == original, "Cancelled PvP change was lost");
                require(world.setGameRuleValue("pvp", Boolean.toString(!original))
                        && listener.calls == 2 && world.getPVP() == original, "PvP rewrite was lost");
            } finally {
                HandlerList.unregisterAll(listener);
                world.setPVP(original);
            }
        });
        check.accept("world-simulation-distance-validation-and-isolation", () -> {
            var other = Bukkit.getWorlds().stream().filter(w -> !w.equals(world)).findFirst().orElseThrow();
            int previous = world.getSimulationDistance(), otherDistance = other.getSimulationDistance();
            int view = world.getViewDistance(), serverDistance = Bukkit.getServer().getSimulationDistance();
            try {
                // The Paper reference bounds the effective simulation distance by the loaded area.
                world.setViewDistance(7);
                world.setSimulationDistance(5);
                require(world.getSimulationDistance() == 5, "Simulation distance stayed at " + world.getSimulationDistance());
                require(other.getSimulationDistance() == otherDistance && world.getViewDistance() == 7
                        && Bukkit.getServer().getSimulationDistance() == serverDistance, "Simulation setting leaked");
                invalid(() -> world.setSimulationDistance(-2));
                invalid(() -> world.setSimulationDistance(33));
                require(world.getSimulationDistance() == 5, "Invalid simulation distance was applied");
                world.setSimulationDistance(2);
                require(world.getSimulationDistance() == 2, "Minimum simulation distance was rejected");
            } finally {
                world.setViewDistance(view);
                world.setSimulationDistance(previous);
            }
        });
        check.accept("world-send-distance-reset-and-isolation", () -> {
            var other = Bukkit.getWorlds().stream().filter(w -> !w.equals(world)).findFirst().orElseThrow();
            int view = world.getViewDistance(), otherSend = other.getSendViewDistance();
            try {
                world.setViewDistance(6);
                world.setSendViewDistance(3);
                require(world.getSendViewDistance() == 3, "Send distance stayed at " + world.getSendViewDistance());
                require(world.getViewDistance() == 6 && other.getSendViewDistance() == otherSend, "Send distance leaked");
                invalid(() -> world.setSendViewDistance(-2));
                invalid(() -> world.setSendViewDistance(33));
                world.setSendViewDistance(9);
                require(world.getSendViewDistance() == 6, "Sent radius exceeded view distance");
                world.setSendViewDistance(-1);
                require(world.getSendViewDistance() == world.getViewDistance(), "Default send distance not restored");
            } finally {
                world.setSendViewDistance(-1);
                world.setViewDistance(view);
            }
        });
        check.accept("world-spawn-settings-and-legacy-aliases", () -> {
            var other = Bukkit.getWorlds().stream().filter(w -> !w.equals(world)).findFirst().orElseThrow();
            var monster = org.bukkit.entity.SpawnCategory.MONSTER;
            var misc = org.bukkit.entity.SpawnCategory.MISC;
            int otherLimit = other.getSpawnLimit(monster);
            long otherPeriod = other.getTicksPerSpawns(monster), period = world.getTicksPerSpawns(monster);
            try {
                world.setSpawnLimit(monster, 23);
                world.setTicksPerSpawns(monster, 13);
                require(world.getMonsterSpawnLimit() == 23 && world.getTicksPerMonsterSpawns() == 13,
                        "Expected 23/13, got " + world.getMonsterSpawnLimit() + "/" + world.getTicksPerMonsterSpawns());
                world.setMonsterSpawnLimit(0);
                world.setTicksPerMonsterSpawns(0);
                require(world.getSpawnLimit(monster) == 0 && world.getTicksPerSpawns(monster) == 0, "Zero ignored");
                require(other.getSpawnLimit(monster) == otherLimit && other.getTicksPerSpawns(monster) == otherPeriod,
                        "Spawn settings leaked to another world");
                invalid(() -> world.setSpawnLimit(misc, 1));
                invalid(() -> world.getTicksPerSpawns(misc));
            } finally {
                world.setSpawnLimit(monster, -1);
                world.setTicksPerSpawns(monster, Math.toIntExact(period));
            }
            require(world.getSpawnLimit(monster) == Bukkit.getServer().getSpawnLimit(monster), "Spawn cap reset failed");
        });
        check.accept("world-bonus-chest-disabled", () -> require(!world.hasBonusChest(), "Unexpected bonus chest"));
        check.accept("world-view-distance-aliases-validation-and-isolation", () -> {
            var other = Bukkit.getWorlds().stream().filter(w -> !w.equals(world)).findFirst().orElseThrow();
            int previous = world.getViewDistance(), otherDistance = other.getViewDistance(), serverDistance = Bukkit.getViewDistance();
            try {
                world.setViewDistance(4);
                require(world.getViewDistance() == 4 && world.getNoTickViewDistance() == 4, "View distance/legacy getter did not follow setter");
                require(other.getViewDistance() == otherDistance && Bukkit.getViewDistance() == serverDistance, "Per-world view distance changed another world or the server default");
                world.setNoTickViewDistance(5);
                require(world.getViewDistance() == 5 && world.getNoTickViewDistance() == 5, "Deprecated no-tick setter did not delegate to view distance");
                invalid(() -> world.setViewDistance(1));
                invalid(() -> world.setViewDistance(33));
                invalid(() -> world.setNoTickViewDistance(1));
                require(world.getViewDistance() == 5, "Invalid view distance changed the effective setting");
                world.setViewDistance(2);
                require(world.getViewDistance() == 2, "Minimum view distance was rejected");
            } finally { world.setViewDistance(previous); }
        });
        check.accept("world-void-settings-roundtrip-and-isolation", () -> {
            var other = Bukkit.getWorlds().stream().filter(w -> !w.equals(world)).findFirst().orElseThrow();
            try (var original = new VoidSettings(world); var otherState = new VoidSettings(other)) {
                world.setVoidDamageEnabled(true);
                world.setVoidDamageAmount(3.5f);
                world.setVoidDamageMinBuildHeightOffset(-16.25);
                require(world.isVoidDamageEnabled() && world.getVoidDamageAmount() == 3.5f
                        && world.getVoidDamageMinBuildHeightOffset() == -16.25, "Void setters/getters do not roundtrip");
                require(otherState.matches(), "Void settings changed another world");
                world.setVoidDamageEnabled(false);
                require(!world.isVoidDamageEnabled() && world.getVoidDamageAmount() == 3.5f
                        && world.getVoidDamageMinBuildHeightOffset() == -16.25, "Disabling void damage discarded its settings");
            }
        });
        check.accept("living-damage-cooldown-native-getter-setter", () -> {
            var pig = world.spawn(air(world), Pig.class);
            pig.setGravity(false);
            pig.setAI(false);
            try {
                var handle = pig.getClass().getMethod("getHandle").invoke(pig);
                var cooldown = Class.forName("net.minecraft.world.entity.LivingEntity").getDeclaredField("damageCooldownTime");
                cooldown.setAccessible(true);
                for (int ticks : new int[] {0, 1, 19, 20, -1}) {
                    pig.setNoDamageTicks(ticks);
                    require(cooldown.getInt(handle) == ticks && pig.getNoDamageTicks() == ticks,
                            "No-damage ticks did not update the native damage cooldown: " + ticks);
                }
                cooldown.setInt(handle, 7);
                require(pig.getNoDamageTicks() == 7, "No-damage getter read a different native timer");
                pig.setNoDamageTicks(0);
            } finally { pig.remove(); }
        });
        check.accept("world-void-native-damage-threshold-and-cancellation", () -> {
            try (var original = new VoidSettings(world)) {
                var pig = world.spawn(air(world), Pig.class);
                pig.setGravity(false);
                pig.setAI(false);
                try (var events = new DamageEvents(pig, plugin)) {
                    double health = pig.getHealth();
                    world.setVoidDamageEnabled(false);
                    below(pig, world.getMinHeight() - 80);
                    require(events.observed.isEmpty() && pig.getHealth() == health && pig.isValid(), "Disabled void damage still hurt the native entity");
                    world.setVoidDamageEnabled(true);
                    world.setVoidDamageAmount(3f);
                    world.setVoidDamageMinBuildHeightOffset(-16.25);
                    pig.setNoDamageTicks(0);
                    below(pig, world.getMinHeight() - 16);
                    require(events.observed.isEmpty() && pig.getHealth() == health, "Native void check ignored the configured height threshold");
                    pig.setNoDamageTicks(0);
                    below(pig, world.getMinHeight() - 17);
                    require(events.observed.size() == 1 && events.observed.getFirst().cause() == EntityDamageEvent.DamageCause.VOID
                            && events.observed.getFirst().amount() == 3 && Math.abs(pig.getHealth() - (health - 3)) < 1e-6, "Native void damage did not use configured amount or VOID event");
                    health = pig.getHealth();
                    events.cancel = true;
                    pig.setNoDamageTicks(0);
                    below(pig, world.getMinHeight() - 17);
                    require(events.observed.size() == 2 && pig.getHealth() == health, "Cancelled native void damage changed health");
                    events.cancel = false;
                    events.replacement = 1.5;
                    pig.setNoDamageTicks(0);
                    below(pig, world.getMinHeight() - 17);
                    require(events.observed.size() == 3 && Math.abs(pig.getHealth() - (health - 1.5)) < 1e-6, "Void event damage edits were ignored: events=" + events.observed + ", health=" + pig.getHealth() + ", expected=" + (health - 1.5) + ", cooldown=" + pig.getNoDamageTicks());
                } finally { pig.remove(); }
            }
        });
        check.accept("world-void-disabled-and-enabled-nonliving-removal", () -> {
            try (var original = new VoidSettings(world)) {
                var item = world.dropItem(air(world), new ItemStack(Material.STONE));
                try {
                    require(item.isValid(), "Could not create nonliving void fixture");
                    world.setVoidDamageEnabled(false);
                    below(item, world.getMinHeight() - 80);
                    require(item.isValid(), "Disabled void check discarded a nonliving entity");
                    world.setVoidDamageEnabled(true);
                    world.setVoidDamageMinBuildHeightOffset(-16.25);
                    below(item, world.getMinHeight() - 17);
                    require(!item.isValid(), "Enabled native void check did not remove nonliving entity");
                } finally { item.remove(); }
            }
        });
    }

    static void verifyNative(World world, BiConsumer<String, WorldRayTraceProbes.Checked> check) {
        check.accept("world-simulation-native-distance-manager", () -> {
            int previous = world.getSimulationDistance();
            try {
                var level = world.getClass().getMethod("getHandle").invoke(world);
                var cache = level.getClass().getMethod("getChunkSource").invoke(level);
                var manager = Class.forName("net.minecraft.server.level.ServerChunkCache").getDeclaredField("distanceManager");
                manager.setAccessible(true);
                var distance = Class.forName("net.minecraft.server.level.DistanceManager").getDeclaredField("simulationDistance");
                distance.setAccessible(true);
                require(previous == distance.getInt(manager.get(cache)), "Wrong initial native simulation distance");
                world.setSimulationDistance(4);
                require(distance.getInt(manager.get(cache)) == 4, "Simulation setting missed the native distance manager");
                invalid(() -> world.setSimulationDistance(1));
                invalid(() -> world.setSendViewDistance(1));
            } finally { world.setSimulationDistance(previous); }
        });
        check.accept("world-view-distance-native-tracker-oracle", () -> {
            int previous = world.getViewDistance();
            try {
                world.setViewDistance(6);
                var level = world.getClass().getMethod("getHandle").invoke(world);
                var cache = level.getClass().getMethod("getChunkSource").invoke(level);
                var field = Class.forName("net.minecraft.server.level.ServerChunkCache").getDeclaredField("chunkMap");
                field.setAccessible(true);
                var chunkMap = field.get(cache);
                var distance = Class.forName("net.minecraft.server.level.ChunkMap").getDeclaredField("serverViewDistance");
                distance.setAccessible(true);
                require(distance.getInt(chunkMap) == 6 && world.getViewDistance() == 6, "World setter changed only a wrapper instead of the native chunk tracker");
            } finally { world.setViewDistance(previous); }
        });
    }

    private static Location air(World world) {
        var point = world.getSpawnLocation().add(3.25, 0, 3.25);
        point.setY(world.getMaxHeight() - 80);
        require(world.getHighestBlockYAt(point.getBlockX(), point.getBlockZ(), HeightMap.WORLD_SURFACE) < point.getBlockY() - 4, "Void fixture overlaps terrain");
        return point;
    }

    /** Direct native positioning/check avoids coupling this oracle to unrelated teleport behavior. */
    private static void below(Entity entity, double y) throws Exception {
        var nativeEntity = entity.getClass().getMethod("getHandle").invoke(entity);
        var location = entity.getLocation();
        nativeEntity.getClass().getMethod("setPos", double.class, double.class, double.class)
                .invoke(nativeEntity, location.getX(), y, location.getZ());
        nativeEntity.getClass().getMethod("checkBelowWorld").invoke(nativeEntity);
    }

    private record Observation(EntityDamageEvent.DamageCause cause, double amount) { }

    private static final class DamageEvents implements Listener, AutoCloseable {
        final UUID entity;
        final List<Observation> observed = new ArrayList<>();
        boolean cancel;
        Double replacement;
        DamageEvents(Entity entity, Plugin plugin) {
            this.entity = entity.getUniqueId();
            plugin.getServer().getPluginManager().registerEvents(this, plugin);
        }
        @EventHandler
        public void damage(EntityDamageEvent event) {
            if (!this.entity.equals(event.getEntity().getUniqueId())) return;
            this.observed.add(new Observation(event.getCause(), event.getDamage()));
            if (this.cancel) event.setCancelled(true);
            else if (this.replacement != null) event.setDamage(this.replacement);
        }
        @Override public void close() { HandlerList.unregisterAll(this); }
    }

    private static final class VoidSettings implements AutoCloseable {
        final World world;
        final boolean enabled;
        final float amount;
        final double offset;
        VoidSettings(World world) {
            this.world = world;
            enabled = world.isVoidDamageEnabled();
            amount = world.getVoidDamageAmount();
            offset = world.getVoidDamageMinBuildHeightOffset();
        }
        boolean matches() {
            return this.world.isVoidDamageEnabled() == enabled && this.world.getVoidDamageAmount() == amount
                    && this.world.getVoidDamageMinBuildHeightOffset() == offset;
        }
        @Override public void close() {
            this.world.setVoidDamageEnabled(enabled);
            this.world.setVoidDamageAmount(amount);
            this.world.setVoidDamageMinBuildHeightOffset(offset);
        }
    }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private static void invalid(Runnable action) { try { action.run(); } catch (IllegalArgumentException expected) { return; } throw new AssertionError("Expected IllegalArgumentException"); }
}
