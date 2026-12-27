package org.cardboardpowered.test;

import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ConversionParams;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Frostbite;

/** Fabric-side observations are restricted to one entity on the disposable server. */
public final class WinterFixture {
    private record Watch(UUID id, Consumer<String> trace, BooleanSupplier veto) {}
    private static volatile Watch watch;

    static void register() {
        if (java.nio.file.Files.exists(java.nio.file.Path.of("capture-heightmaps"))) {
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(server ->
                    checkHeightmaps(server.overworld()));
        }
        // Only the standalone Fabric control in world_upgrade.py requests a sample.
        if (java.nio.file.Files.exists(java.nio.file.Path.of("capture-biomes"))) {
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(server -> {
                var level = server.overworld();
                var spawn = level.getLevelData().getRespawnData().pos();
                int x = spawn.getX() + 256, y = level.getMinY() + 8, z = spawn.getZ() + 256;
                var sample = new java.util.ArrayList<String>();
                sample.add(x + "," + y + "," + z);
                for (int dy = -6; dy <= 6; dy++)
                    for (int dz = -6; dz <= 6; dz++)
                        for (int dx = -6; dx <= 6; dx++)
                            sample.add(Port263Fixture.storedBiome(level, x + dx, y + dy, z + dz));
                try {
                    java.nio.file.Files.write(java.nio.file.Path.of("fabric-biomes.txt"), sample);
                } catch (java.io.IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            });
        }
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            var active = watch;
            if (active == null || !active.id.equals(entity.getUUID())) return true;
            active.trace.accept("fabric-damage:" + amount);
            return !active.veto.getAsBoolean();
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, amount, blocked) -> {
            var active = watch;
            if (active != null && active.id.equals(entity.getUUID())) active.trace.accept("fabric-after");
        });
        ServerLivingEntityEvents.MOB_CONVERSION.register((previous, converted, context) -> {
            var active = watch;
            if (active != null && active.id.equals(previous.getUUID())) active.trace.accept("fabric-conversion");
        });
    }

    // Check both the saved biome fixture and a new chunk, including all four
    // maps discarded by schema 5138. Derive the oracle from the blocks.
    private static void checkHeightmaps(ServerLevel level) {
        var spawn = level.getLevelData().getRespawnData().pos();
        var report = new java.util.ArrayList<String>();
        for (int offset : new int[]{256, 1024}) {
            int x = spawn.getX() + offset, z = spawn.getZ() + offset;
            var chunk = level.getChunk(x >> 4, z >> 4);
            var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
            for (var type : net.minecraft.world.level.chunk.status.ChunkStatus.FULL.heightmapsAfter()
                    .stream().sorted().toList()) {
                for (int dx = 0; dx < 16; dx++) {
                    int px = (x & ~15) + dx;
                    int y = level.getMaxY();
                    while (y >= level.getMinY() && !type.isOpaque().test(chunk.getBlockState(pos.set(px, y, z)))) y--;
                    int height = chunk.getHeight(type, dx, z & 15);
                    if (height != y) throw new AssertionError(type + " at " + px + "," + z + ": " + height + " != " + y);
                    report.add(offset + " " + type + " " + dx + " " + height);
                }
            }
        }
        try {
            java.nio.file.Files.write(java.nio.file.Path.of("heightmaps.txt"), report);
        } catch (java.io.IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
    }

    public static AutoCloseable observe(UUID target, Consumer<String> trace, BooleanSupplier veto) {
        if (watch != null) throw new IllegalStateException("Nested winter probe");
        watch = new Watch(target, trace, veto);
        return () -> watch = null;
    }

    public static UUID convert(Object source) {
        var mob = (Mob) source;
        var params = ConversionParams.single(mob, true, true);
        Mob result = mob instanceof Frostbite
                ? mob.convertTo(EntityTypes.ZOMBIE, params, zombie -> {})
                : mob.convertTo(EntityTypes.FROSTBITE, params, frost -> {});
        return result == null ? null : result.getUUID();
    }

    // Advance the actual server block-entity ticker, without waiting several
    // minutes per song or substituting a Bukkit inventory swap for a playlist.
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void playNext(Object handle, int x, int y, int z) {
        var level = (ServerLevel) handle;
        var pos = new net.minecraft.core.BlockPos(x, y, z);
        var box = (net.minecraft.world.level.block.entity.JukeboxBlockEntity) level.getBlockEntity(pos);
        var song = box.getTheItem().getItem();
        for (int tick = 0; tick < 8000; tick++) {
            var state = level.getBlockState(pos);
            net.minecraft.world.level.block.entity.BlockEntityTicker ticker = state.getTicker(level, box.getType());
            if (ticker == null) throw new AssertionError("Missing native jukebox ticker");
            ticker.tick(level, pos, state, box);
            if (!box.getTheItem().isEmpty() && box.getTheItem().getItem() != song) return;
        }
        throw new AssertionError("No native playlist transition from " + song + " to next track, current=" + box.getTheItem());
    }

    public static int step(Object target, int x, int y, int z) {
        var entity = (LivingEntity) target;
        var level = (ServerLevel) entity.level();
        var pos = new net.minecraft.core.BlockPos(x, y, z);
        var state = level.getBlockState(pos);
        entity.setPos(x + 0.5, y + 1.0, z + 0.5);
        entity.setOnGround(true);
        state.getBlock().stepOn(level, pos, state, entity);
        var result = level.getBlockState(pos);
        return result.is(state.getBlock())
                ? result.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AGE_3) : -1;
    }

    public static void freeze(Object target, int ticks) {
        var entity = (LivingEntity) target;
        if (ticks == 0) entity.clearFreeze();
        else entity.freezeForTicks(ticks);
    }

    public static boolean attack(Object source, Object target) {
        var attacker = (Frostbite) source;
        return attacker.doHurtTarget((ServerLevel) attacker.level(), (LivingEntity) target);
    }
}
