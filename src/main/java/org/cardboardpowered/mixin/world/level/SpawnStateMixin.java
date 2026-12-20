package org.cardboardpowered.mixin.world.level;

import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import org.bukkit.craftbukkit.util.CraftSpawnCategory;
import org.cardboardpowered.bridge.world.level.SpawnStateBridge;
import org.cardboardpowered.impl.world.CraftWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NaturalSpawner.SpawnState.class)
public abstract class SpawnStateMixin implements SpawnStateBridge {
    @Unique private CraftWorld cardboard$spawnWorld;

    @Override
    public void cardboard$setSpawnWorld(CraftWorld world) {
        this.cardboard$spawnWorld = world;
    }

    @Inject(method = "canSpawnForCategoryGlobal", at = @At("HEAD"), cancellable = true)
    private void cardboard$checkWorldLimits(MobCategory type, CallbackInfoReturnable<Boolean> result) {
        var world = this.cardboard$spawnWorld;
        if (world == null || type == MobCategory.MISC) return;
        var category = CraftSpawnCategory.toBukkit(type);
        long interval = world.getTicksPerSpawns(category);
        if (interval == 0 || (interval > 1 && world.getHandle().getGameTime() % interval != 0)) {
            result.setReturnValue(false);
            return;
        }
        int limit = world.getSpawnLimit(category);
        if (limit < 0 || limit == type.getMaxInstancesPerChunk()) return;
        var state = (NaturalSpawner.SpawnState) (Object) this;
        long cap = (long) limit * state.getSpawnableChunkCount() / NaturalSpawner.MAGIC_NUMBER;
        result.setReturnValue(state.getMobCategoryCounts().getInt(type) < cap);
    }
}
