package org.cardboardpowered.mixin.server.level;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.NaturalSpawner;
import org.cardboardpowered.bridge.world.level.LevelBridge;
import org.cardboardpowered.bridge.world.level.SpawnStateBridge;
import org.spongepowered.asm.mixin.injection.At;
import org.cardboardpowered.bridge.server.level.ServerChunkCacheBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(ServerChunkCache.class)
public abstract class ServerChunkCacheMixin implements ServerChunkCacheBridge {

    @Shadow
    private boolean spawnEnemies;

    private boolean cardboard$spawnFriendlies = true;

    @Override
    public boolean cardboard$getSpawnFriendlies() {
        return this.cardboard$spawnFriendlies;
    }

    @Override
    public boolean cardboard$getSpawnEnemies() {
        return this.spawnEnemies;
    }

    @Override
    public void cardboard$setSpawnSettings(boolean spawnEnemies, boolean spawnFriendlies) {
        this.spawnEnemies = spawnEnemies;
        this.cardboard$spawnFriendlies = spawnFriendlies;
    }

    // One state per tick. Leave vanilla's category filter and per-player caps intact.
    @ModifyExpressionValue(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/NaturalSpawner;createState(ILjava/lang/Iterable;Lnet/minecraft/world/level/NaturalSpawner$ChunkGetter;Lnet/minecraft/world/level/LocalMobCapCalculator;)Lnet/minecraft/world/level/NaturalSpawner$SpawnState;"))
    private NaturalSpawner.SpawnState cardboard$bindSpawnWorld(NaturalSpawner.SpawnState state) {
        var world = ((LevelBridge) ((ServerChunkCache) (Object) this).getLevel()).cardboard$getWorld();
        ((SpawnStateBridge) (Object) state).cardboard$setSpawnWorld(world);
        return state;
    }

    @ModifyConstant(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V",
            constant = @Constant(longValue = 400L))
    private long cardboard$animalSpawnPeriod(long vanilla) {
        var world = ((LevelBridge) ((ServerChunkCache) (Object) this).getLevel()).cardboard$getWorld();
        if (world == null) return vanilla;
        long interval = world.getTicksPerSpawns(org.bukkit.entity.SpawnCategory.ANIMAL);
        // Zero is rejected by SpawnState before placement. Never divide by zero.
        return interval <= 0 ? vanilla : interval;
    }
}
