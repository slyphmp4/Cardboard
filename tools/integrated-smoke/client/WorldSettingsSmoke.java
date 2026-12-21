package org.cardboardpowered.smoke;

import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.World;
import org.cardboardpowered.bridge.world.level.LevelBridge;

/** The connected owner and a fresh TCP guest must observe the configured world radius. */
final class WorldSettingsSmoke {
    static final int RADIUS = 4;
    static final int SIMULATION = 3;
    private static volatile World world;
    private static volatile MinecraftServer server;
    private static volatile int previous, previousSimulation;
    private static volatile boolean retainForGuest, validated;
    private static volatile long deadline;
    private static CompletableFuture<Void> cleanup;

    static void begin(ServerPlayer owner, boolean lan) {
        require(world == null, "Previous world radius probe was not cleaned up");
        world = ((LevelBridge) owner.level()).cardboard$getWorld();
        server = owner.level().getServer();
        previous = world.getViewDistance();
        previousSimulation = world.getSimulationDistance();
        verifySpawnFilter(owner);
        verifyBlockEntityCounts(owner);
        retainForGuest = lan;
        validated = false;
        cleanup = null;
        deadline = System.nanoTime() + 25_000_000_000L;
        try {
            world.setViewDistance(RADIUS + 1);
            world.setSendViewDistance(RADIUS);
            world.setSimulationDistance(SIMULATION);
            require(world.getViewDistance() == RADIUS + 1 && world.getSendViewDistance() == RADIUS
                    && world.getSimulationDistance() == SIMULATION, "World distances ignored");
            var player = org.bukkit.Bukkit.getPlayer(owner.getUUID());
            require(player != null && player.getViewDistance() == world.getViewDistance()
                    && player.getSendViewDistance() == RADIUS && player.getSimulationDistance() == SIMULATION,
                    "Player distances did not follow the current world");
            require(owner.getChunkTrackingView() instanceof net.minecraft.server.level.ChunkTrackingView.Positioned view
                    && view.viewDistance() <= RADIUS, "Native chunk tracker ignored send distance");
        } catch (Throwable failure) {
            restore();
            reset();
            throw failure;
        }
    }

    static boolean finishClient(Minecraft client) throws ReflectiveOperationException {
        require(System.nanoTime() < deadline, "Owner did not receive the configured world chunk-radius packet");
        if (!validated) {
            if (clientRadius(client) != RADIUS || client.level.getServerSimulationDistance() != SIMULATION) return false;
            validated = true;
            System.out.println("WORLD_VIEW_DISTANCE_OWNER_PACKET_PASS");
        }
        if (retainForGuest) return true;
        if (cleanup == null) {
            cleanup = CompletableFuture.runAsync(WorldSettingsSmoke::restore, server);
        }
        if (!cleanup.isDone()) return false;
        cleanup.join();
        reset();
        return true;
    }

    static void finishGuest() {
        require(world != null && validated && retainForGuest && world.getSendViewDistance() == RADIUS,
                "Guest joined without a retained world view-distance override");
        restore();
        System.out.println("WORLD_VIEW_DISTANCE_GUEST_PACKET_PASS");
        reset();
    }

    static int clientRadius(Minecraft client) throws ReflectiveOperationException {
        var connection = client.getConnection();
        if (connection == null) return -1;
        try {
            return ((Number) connection.getClass().getMethod("getServerChunkRadius").invoke(connection)).intValue();
        } catch (NoSuchMethodException absentGetter) {
            for (Class<?> type = connection.getClass(); type != null; type = type.getSuperclass()) {
                try {
                    var field = type.getDeclaredField("serverChunkRadius");
                    field.setAccessible(true);
                    return field.getInt(connection);
                } catch (NoSuchFieldException nextClass) { }
            }
            throw new IllegalStateException("Client radius field is missing: " + java.util.Arrays.toString(connection.getClass().getDeclaredFields()));
        }
    }

    private static void restore() {
        world.setSendViewDistance(-1);
        world.setViewDistance(previous);
        world.setSimulationDistance(previousSimulation);
    }

    private static void verifyBlockEntityCounts(ServerPlayer owner) {
        var level = owner.level();
        var map = (org.cardboardpowered.bridge.server.level.ChunkMapBridge) level.getChunkSource().chunkMap;
        var active = map.getChunkHoldersBF().values().stream()
                .map(net.minecraft.server.level.ChunkHolder::getTickingChunk)
                .filter(java.util.Objects::nonNull).toList();
        var pos = new net.minecraft.core.BlockPos(owner.getBlockX(), level.getMaxY() - 3, owner.getBlockZ());
        var before = level.getBlockState(pos);
        require(before.isAir(), "Counter probe requires free space");
        try {
            level.setBlock(pos, net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState(), 2);
            int total = active.stream().mapToInt(chunk -> chunk.blockEntities.size()).sum();
            require(world.getTileEntityCount() == total && world.getTickableTileEntityCount() == level.blockEntityTickers.size(),
                    "Block entity counts differ from live native counters");
            System.out.println("WORLD_BLOCK_ENTITY_COUNT_PASS total=" + total + " tickers=" + level.blockEntityTickers.size());
        } finally {
            level.setBlock(pos, before, 2);
        }
    }

    private static void verifySpawnFilter(ServerPlayer owner) {
        var monster = net.minecraft.world.entity.MobCategory.MONSTER;
        var state = net.minecraft.world.level.NaturalSpawner.createState(289, owner.level(),
                (pos, consumer) -> {}, new net.minecraft.world.level.LocalMobCapCalculator(
                        owner.level().getChunkSource().chunkMap));
        var bridge = (org.cardboardpowered.bridge.world.level.SpawnStateBridge) (Object) state;
        bridge.cardboard$setSpawnWorld((org.cardboardpowered.impl.world.CraftWorld) world);
        try {
            world.setTicksPerMonsterSpawns(1);
            world.setMonsterSpawnLimit(0);
            require(!filtered(state).contains(monster), "Zero limit ignored by native spawn filter");
            world.setMonsterSpawnLimit(1);
            require(filtered(state).contains(monster), "Positive limit ignored by native spawn filter");
            world.setTicksPerMonsterSpawns(0);
            require(!filtered(state).contains(monster), "Zero interval ignored by native spawn filter");
            world.setTicksPerMonsterSpawns(13);
            require(filtered(state).contains(monster) == (owner.level().getGameTime() % 13 == 0),
                    "Native category filter ignored the configured interval");
        } finally {
            bridge.cardboard$setSpawnWorld(null);
            world.setMonsterSpawnLimit(-1);
            world.setTicksPerMonsterSpawns(-1);
        }
        require(world.getMonsterSpawnLimit() == org.bukkit.Bukkit.getServer().getMonsterSpawnLimit()
                && world.getTicksPerMonsterSpawns() == org.bukkit.Bukkit.getServer().getTicksPerMonsterSpawns(),
                "World spawn defaults not restored");
    }

    private static java.util.List<net.minecraft.world.entity.MobCategory> filtered(
            net.minecraft.world.level.NaturalSpawner.SpawnState state) {
        return net.minecraft.world.level.NaturalSpawner.getFilteredSpawningCategories(state, true, true);
    }

    private static void reset() {
        world = null;
        server = null;
        retainForGuest = false;
        validated = false;
        cleanup = null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
