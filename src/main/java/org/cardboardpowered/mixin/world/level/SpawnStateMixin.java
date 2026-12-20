package org.cardboardpowered.mixin.world.level;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import org.bukkit.craftbukkit.util.CraftSpawnCategory;
import org.cardboardpowered.bridge.world.level.SpawnStateBridge;
import org.cardboardpowered.impl.world.CraftWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(NaturalSpawner.SpawnState.class)
public abstract class SpawnStateMixin implements SpawnStateBridge {
    @Unique private CraftWorld cardboard$spawnWorld;

    @Override
    public void cardboard$setSpawnWorld(CraftWorld world) {
        this.cardboard$spawnWorld = world;
    }

    // Only the global cap changes. Local caps, mob rules and placement checks stay native.
    @ModifyReturnValue(method = "canSpawnForCategoryGlobal", at = @At("RETURN"))
    private boolean cardboard$checkWorldLimits(boolean original, MobCategory type) {
        var world = this.cardboard$spawnWorld;
        if (world == null || type == MobCategory.MISC) return original;
        var category = CraftSpawnCategory.toBukkit(type);
        long period = world.getTicksPerSpawns(category);
        if (period == 0 || (period > 1 && world.getHandle().getGameTime() % period != 0)) return false;
        int limit = world.getSpawnLimit(category);
        if (limit == 0) return false;
        if (limit < 0 || limit == type.getMaxInstancesPerChunk()) return original;
        var state = (NaturalSpawner.SpawnState) (Object) this;
        long cap = (long) limit * state.getSpawnableChunkCount() / NaturalSpawner.MAGIC_NUMBER;
        return state.getMobCategoryCounts().getInt(type) < cap;
    }
}
