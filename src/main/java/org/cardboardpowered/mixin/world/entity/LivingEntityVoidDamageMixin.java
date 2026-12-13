package org.cardboardpowered.mixin.world.entity;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import org.cardboardpowered.bridge.world.level.LevelBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(LivingEntity.class)
public abstract class LivingEntityVoidDamageMixin {
    @ModifyConstant(method = "onBelowWorld", constant = @Constant(floatValue = 4.0F))
    private float cardboard$voidDamageAmount(float original) {
        return ((LivingEntity) (Object) this).level() instanceof ServerLevel level
                ? ((LevelBridge) level).cardboard$getWorld().getVoidDamageAmount() : original;
    }
}
