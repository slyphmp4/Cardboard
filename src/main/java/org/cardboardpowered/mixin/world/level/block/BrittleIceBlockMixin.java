package org.cardboardpowered.mixin.world.level.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BrittleIceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BrittleIceBlock.class)
public abstract class BrittleIceBlockMixin {
    // Vanilla checks immunity and scheduled ticks before it attempts this change.
    @WrapOperation(method = "stepOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/BrittleIceBlock;slightlyMelt(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean cardboard$entityCrack(BrittleIceBlock block, BlockState state, Level level, BlockPos pos,
            Operation<Boolean> original, @Local(argsOnly = true) Entity actor) {
        int age = state.getValue(BlockStateProperties.AGE_3);
        if (age < 3 && !CraftEventFactory.callEntityChangeBlockEvent(actor, pos,
                state.setValue(BlockStateProperties.AGE_3, age + 1))) return false;
        return original.call(block, state, level, pos);
    }

    @Inject(method = "melt", at = @At("HEAD"), cancellable = true)
    private void cardboard$beforeBreak(BlockState state, Level level, BlockPos pos, CallbackInfo ci) {
        if (level instanceof ServerLevel && CraftEventFactory.callBlockFadeEvent(level, pos,
                ((IceBlockAccessor) this).cardboard$meltsInto()).isCancelled()) ci.cancel();
    }
}
