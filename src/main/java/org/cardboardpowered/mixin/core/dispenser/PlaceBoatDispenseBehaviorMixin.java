package org.cardboardpowered.mixin.core.dispenser;

import net.minecraft.world.item.ItemStack;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.PlaceBoatDispenseBehavior;
import org.cardboardpowered.bridge.DispenseSourceBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(PlaceBoatDispenseBehavior.class)
public abstract class PlaceBoatDispenseBehaviorMixin {
    @ModifyArgs(method = "execute", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/vehicle/boat/AbstractBoat;setInitialPos(DDD)V"))
    private void cardboard$location(Args args, BlockSource source, ItemStack stack) {
        var location = ((DispenseSourceBridge) (Object) source).cardboard$velocity();
        if (location != null) args.setAll(location.getX(), location.getY(), location.getZ());
    }
}
