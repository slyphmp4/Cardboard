package org.cardboardpowered.mixin.core.dispenser;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.ShearsDispenseItemBehavior;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Shearable;
import net.minecraft.world.item.ItemStack;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.block.BlockShearEntityEvent;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ShearsDispenseItemBehavior.class)
public abstract class ShearsDispenseItemBehaviorMixin {
    // tryShearEntity is static and has no BlockSource. Preserve it across nested
    // activations without leaking a world or the previous dispenser's inventory.
    @Unique private static final ThreadLocal<BlockSource> cardboard$source = new ThreadLocal<>();

    @WrapMethod(method = "execute")
    private ItemStack cardboard$withSource(BlockSource source, ItemStack stack, Operation<ItemStack> original) {
        BlockSource previous = cardboard$source.get();
        cardboard$source.set(source);
        try {
            return original.call(source, stack);
        } finally {
            if (previous == null) cardboard$source.remove();
            else cardboard$source.set(previous);
        }
    }

    @WrapOperation(method = "tryShearEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Shearable;shear(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/sounds/SoundSource;Lnet/minecraft/world/item/ItemStack;)V"))
    private static void cardboard$shear(Shearable sheep, ServerLevel level, SoundSource sound, ItemStack stack,
            Operation<Void> original, @com.llamalad7.mixinextras.sugar.Cancellable
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        BlockSource source = cardboard$source.get();
        if (source != null && sheep instanceof EntityBridge target) {
            var event = new BlockShearEntityEvent(CraftBlock.at(level, source.pos()), target.getBukkitEntity(),
                    CraftItemStack.asBukkitCopy(stack), new java.util.ArrayList<>());
            if (!event.callEvent()) {
                cir.setReturnValue(false);
                return;
            }
        }
        original.call(sheep, level, sound, stack);
    }
}
