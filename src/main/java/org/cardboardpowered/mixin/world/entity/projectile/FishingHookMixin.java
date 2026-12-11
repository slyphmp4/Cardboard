package org.cardboardpowered.mixin.world.entity.projectile;

import net.minecraft.world.entity.projectile.FishingHook;
import org.bukkit.entity.FishHook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(FishingHook.class)
public abstract class FishingHookMixin {
    @ModifyConstant(method = "shouldStopFishing", constant = @Constant(doubleValue = 1024.0D))
    private double cardboard$maxDistanceSquared(double original) {
        double distance = ((FishHook) ((FishingHook) (Object) this).getBukkitEntity()).getMaxFishHookDistance();
        return distance * distance;
    }
}
