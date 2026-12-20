package org.cardboardpowered.mixin.server.level;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.NaturalSpawner;
import org.bukkit.entity.SpawnCategory;
import org.cardboardpowered.bridge.server.level.ServerChunkCacheBridge;
import org.cardboardpowered.bridge.world.level.LevelBridge;
import org.cardboardpowered.bridge.world.level.SpawnStateBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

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

    // Bind only the state used for this level's native category filter.
    @ModifyArg(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;)V", index = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/NaturalSpawner;getFilteredSpawningCategories(Lnet/minecraft/world/level/NaturalSpawner$SpawnState;ZZ)Ljava/util/List;"))
    private NaturalSpawner.SpawnState cardboard$bindSpawnWorld(NaturalSpawner.SpawnState state) {
        var world = ((LevelBridge) ((ServerChunkCache) (Object) this).getLevel()).cardboard$getWorld();
        ((SpawnStateBridge) (Object) state).cardboard$setSpawnWorld(world);
        return state;
    }

    @ModifyConstant(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            constant = @Constant(longValue = 400L))
    private long cardboard$animalSpawnPeriod(long vanilla) {
        var world = ((LevelBridge) ((ServerChunkCache) (Object) this).getLevel()).cardboard$getWorld();
        if (world == null) return vanilla;
        long period = world.getTicksPerSpawns(SpawnCategory.ANIMAL);
        // The global filter disables zero periods. Keep the native divisor nonzero.
        return period > 0 ? period : vanilla;
    }
}
