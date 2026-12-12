package org.cardboardpowered.mixin.world.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.ConversionParams;
import net.minecraft.world.entity.ConversionTracker;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ConversionTracker.class)
public abstract class ConversionTrackerMixin {
    @Shadow @Final private int totalConversionTime;
    @Shadow public int conversionTime;

    // A veto at time zero must not retry the same conversion on every subsequent tick.
    @WrapOperation(method = "doConversion", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Mob;convertTo(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/entity/ConversionParams;Lnet/minecraft/world/entity/ConversionParams$AfterConversion;)Lnet/minecraft/world/entity/Mob;"))
    private Mob cardboard$retryLater(Mob previous, EntityType<?> type, ConversionParams params,
            ConversionParams.AfterConversion<?> after, Operation<Mob> original) {
        Mob converted = original.call(previous, type, params, after);
        if (converted == null && (type == EntityTypes.FROSTBITE || previous.getType() == EntityTypes.FROSTBITE)) {
            this.conversionTime = this.totalConversionTime;
        }
        return converted;
    }
}
