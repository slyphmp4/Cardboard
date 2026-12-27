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
import net.minecraft.world.level.block.Blocks;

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
            System.out.println("SPAWN_SITE round=" + visits + " center=" + center);
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (player == null || level != level.getServer().overworld() || entity.getType() == EntityTypes.SLIME
                    || entity.getType().getCategory() != MobCategory.MONSTER || entity.tickCount > 1) return;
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
