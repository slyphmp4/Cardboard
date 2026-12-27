package org.cardboardpowered.test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/** Never summons mobs. Only observe new hostile entities in two isolated plains areas. */
final class SpawnControl {
    private static final int SAVED = 128, FRESH = 256;
    private final Set<UUID> arrivals = new HashSet<>();
    private ServerPlayer player;
    private int visits, center;

    private static BlockPos marker(ServerLevel level, int x, int z) {
        return new BlockPos((x << 4) + 1, level.getMinY() + 2, (z << 4) + 1);
    }

    static void prepare(ServerLevel level) {
        // A buried marker forces a real save without changing spawnable surfaces.
        for (int x = SAVED - 4; x <= SAVED + 4; x++) {
            for (int z = SAVED - 4; z <= SAVED + 4; z++) {
                level.setBlockAndUpdate(marker(level, x, z), Blocks.ANDESITE.defaultBlockState());
            }
        }
    }

    private int sample(ServerLevel level, MapItemSavedData map, BlockPos pos) {
        // A scale-zero map visits one of sixteen stripes per call. Leave the
        // heightmap lookup and color calculation entirely to the game.
        for (int pass = 0; pass < 16; ++pass) ((MapItem) Items.FILLED_MAP).update(level, player, map);
        int x = 64 + pos.getX() - map.centerX, z = 64 + pos.getZ() - map.centerZ;
        return Byte.toUnsignedInt(map.colors[x + z * 128]);
    }

    private void checkSurface(ServerLevel level, int point) {
        var pos = new BlockPos(point + 2, 80, point + 2);
        if (!level.getBlockState(pos).isAir()) throw new AssertionError("Unexpected map control terrain");
        var map = MapItemSavedData.createFresh(point, point, (byte) 0, true, false, level.dimension());
        int before = sample(level, map, pos);
        int after;
        level.setBlockAndUpdate(pos, Blocks.WOOL.blue().defaultBlockState());
        try {
            after = sample(level, map, pos);
        } finally {
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
        int restored = sample(level, map, pos);
        if (before == 0 || after == 0 || after == before || restored != before)
            throw new AssertionError("Map missed a surface update " + before + "/" + after + "/" + restored);
        System.out.println("MAP_SURFACE_PASS round=" + visits + " colors=" + before + "/" + after + "/" + restored);
    }

    void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var guests = server.getPlayerList().getPlayers();
            if (guests.isEmpty() || player == guests.getFirst()) return;
            player = guests.getFirst();
            if (++visits > 2 || !player.isCreative()) throw new AssertionError("Wrong spawn observation session");
            center = visits == 1 ? SAVED : FRESH;
            var level = server.overworld();
            var clock = level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(WorldClocks.OVERWORLD);
            level.clockManager().setTotalTicks(clock, 18000L);
            level.clockManager().setPaused(clock, true);
            int point = (center << 4) + 8;
            level.getChunk(center, center);
            player.teleportTo(point + 0.5, level.getMinY() + 4, point + 0.5);
            checkSurface(level, point);
            System.out.println("SPAWN_SITE round=" + visits + " center=" + center);
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity.getType().getCategory() != MobCategory.MONSTER) return;
            // An illegally inserted mob can vanish before the next tick or
            // spawn just outside the sample. Check every load for cancellations.
            System.out.println("SPAWN_ENTITY_LOAD id=" + entity.getUUID());
            if (player == null || level != level.getServer().overworld() || entity.getType() == EntityTypes.SLIME
                    || entity.tickCount > 1) return;
            var chunk = entity.chunkPosition();
            if (Math.abs(chunk.x() - center) > 4 || Math.abs(chunk.z() - center) > 4) return;
            boolean old = level.getBlockState(marker(level, chunk.x(), chunk.z())).is(Blocks.ANDESITE);
            if (old != (center == SAVED)) throw new AssertionError("Wrong chunk provenance at " + chunk);
            if (arrivals.add(entity.getUUID())) {
                System.out.println("SPAWN_OBSERVED round=" + visits + " old=" + old + " type=" + entity.getType()
                        + " tick=" + level.getGameTime() + " id=" + entity.getUUID());
            }
        });
    }
}
