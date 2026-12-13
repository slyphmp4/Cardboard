package org.cardboardpowered.mixin.world.level.material;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.event.block.BlockFromToEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FlowingFluid.class)
public abstract class FlowingFluidMixin {
    @Inject(method = "spreadTo", at = @At("HEAD"), cancellable = true)
    private void cardboard$flow(LevelAccessor level, BlockPos target, BlockState state, Direction direction,
            FluidState fluid, CallbackInfo ci) {
        if (!(level instanceof net.minecraft.server.level.ServerLevel server)) return;
        if (BlockFromToEvent.getHandlerList().getRegisteredListeners().length == 0) return;
        var source = CraftBlock.at(server, target.relative(direction.getOpposite()));
        var event = new BlockFromToEvent(source, CraftBlock.notchToBlockFace(direction));
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) ci.cancel();
    }
}
