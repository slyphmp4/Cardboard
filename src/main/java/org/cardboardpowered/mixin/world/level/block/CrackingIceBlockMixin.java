package org.cardboardpowered.mixin.world.level.block;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraft.world.level.block.CrackingIceBlock")
public abstract class CrackingIceBlockMixin {
    // Includes propagated cracking without attributing neighbours to the entity
    // that stepped on the original block. The final melt fires its own event.
    @Inject(method = "slightlyMelt", at = @At("HEAD"), cancellable = true)
    private void cardboard$beforeCrack(BlockState state, Level level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (!(level instanceof ServerLevel)) return;
        int age = state.getValue(BlockStateProperties.AGE_3);
        if (age < 3 && CraftEventFactory.callBlockFadeEvent(level, pos,
                state.setValue(BlockStateProperties.AGE_3, age + 1)).isCancelled()) {
            cir.setReturnValue(false);
        }
    }
}
