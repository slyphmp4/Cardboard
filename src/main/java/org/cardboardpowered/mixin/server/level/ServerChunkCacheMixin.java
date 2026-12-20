package org.cardboardpowered.mixin.server.level;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.entity.MobCategory;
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

    // Bind only during the once-per-tick category filter. Keep vanilla local caps,
    // hostile spawn flags and the per-chunk placement checks intact.
    @WrapOperation(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/NaturalSpawner;getFilteredSpawningCategories(Lnet/minecraft/world/level/NaturalSpawner$SpawnState;ZZ)Ljava/util/List;"))
    private List<MobCategory> cardboard$filterSpawns(NaturalSpawner.SpawnState state, boolean enemies,
            boolean periodic, Operation<List<MobCategory>> original) {
        var level = ((ServerChunkCache) (Object) this).getLevel();
        var world = ((LevelBridge) level).cardboard$getWorld();
        if (world == null) return original.call(state, enemies, periodic);
        var bridge = (SpawnStateBridge) (Object) state;
        bridge.cardboard$setSpawnWorld(world);
        try {
            // The Bukkit animal interval replaces the hard-coded 400-tick gate.
            return original.call(state, enemies, true);
        } finally {
            bridge.cardboard$setSpawnWorld(null);
        }
    }
}
