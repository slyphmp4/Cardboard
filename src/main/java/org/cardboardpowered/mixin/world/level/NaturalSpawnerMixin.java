package org.cardboardpowered.mixin.world.level;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.animal.feline.Ocelot;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.cardboardpowered.bridge.server.level.ServerChunkCacheBridge;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
import org.cardboardpowered.bridge.world.level.LevelBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NaturalSpawner.class)
public abstract class NaturalSpawnerMixin {

    @Unique private static final String CARDBOARD_NATURAL_SPAWN =
            "spawnCategoryForPosition(Lnet/minecraft/world/entity/MobCategory;Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/level/NaturalSpawner$SpawnPredicate;Lnet/minecraft/world/level/NaturalSpawner$AfterSpawnCallback;)V";

    @Inject(method = "spawnCategoryForChunk", at = @At("HEAD"), cancellable = true)
    private static void cardboard$respectFriendlySpawnFlag(
            MobCategory category,
            ServerLevel level,
            LevelChunk chunk,
            NaturalSpawner.SpawnPredicate extraTest,
            NaturalSpawner.AfterSpawnCallback spawnCallback,
            CallbackInfo ci) {
        if (category.isFriendly()
                && !((ServerChunkCacheBridge) (Object) level.getChunkSource())
                        .cardboard$getSpawnFriendlies()) {
            ci.cancel();
        }
    }

    // Only the tick spawner, after finalizeSpawn. Leave chunk generation,
    // custom plugin spawns, placement predicates and insertion to their owners.
    @WrapWithCondition(method = CARDBOARD_NATURAL_SPAWN, require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntityWithPassengers(Lnet/minecraft/world/entity/Entity;)V"))
    private static boolean cardboard$naturalSpawn(ServerLevel level, Entity root) {
        var world = ((LevelBridge) level).cardboard$getWorld();
        // Snapshot new riders before listeners can change the passenger tree.
        var group = root.isVehicle() ? root.getSelfAndPassengers().toList() : List.of(root);
        for (Entity entity : group) {
            if (!(entity instanceof Mob) || ((EntityBridge) entity).isValidBF()) continue;
            var reason = entity instanceof Ocelot ocelot && ocelot.isBaby()
                    ? SpawnReason.OCELOT_BABY : SpawnReason.NATURAL;
            if (entity.isRemoved() || !world.cardboard$callSpawnEvent(entity, reason)) {
                for (Entity member : group) {
                    if (!member.isRemoved() && !((EntityBridge) member).isValidBF()) member.discard();
                }
                return false;
            }
        }
        return !root.isRemoved();
    }

    // Vanilla increments both counters immediately before insertion. As in
    // Paper, a discarded mob consumes neither group space nor local/global cap.
    @WrapWithCondition(method = CARDBOARD_NATURAL_SPAWN, require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/NaturalSpawner$AfterSpawnCallback;run(Lnet/minecraft/world/entity/Mob;Lnet/minecraft/world/level/chunk/ChunkAccess;)V"))
    private static boolean cardboard$countNaturalSpawn(NaturalSpawner.AfterSpawnCallback callback, Mob mob, ChunkAccess chunk,
            @Local(name = "clusterSize") LocalIntRef clusterSize, @Local(name = "groupSize") LocalIntRef groupSize) {
        if (!mob.isRemoved()) return true;
        clusterSize.set(clusterSize.get() - 1);
        groupSize.set(groupSize.get() - 1);
        return false;
    }
}
