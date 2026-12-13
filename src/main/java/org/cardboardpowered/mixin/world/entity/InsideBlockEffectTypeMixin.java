package org.cardboardpowered.mixin.world.entity;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectType;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(InsideBlockEffectType.class)
public abstract class InsideBlockEffectTypeMixin {
    // Only skip the automatic increment. Powder snow still marks the entity as
    // inside the block, and explicit plugin and NBT writes remain available.
    @WrapWithCondition(method = "lambda$static$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;setTicksFrozen(I)V"))
    private static boolean cardboard$allowFreezing(Entity entity, int ticks) {
        return !((EntityBridge) entity).cardboard$isFreezeLocked();
    }
}
