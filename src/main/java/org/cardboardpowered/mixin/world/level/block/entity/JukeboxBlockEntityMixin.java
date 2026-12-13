package org.cardboardpowered.mixin.world.level.block.entity;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(JukeboxBlockEntity.class)
public abstract class JukeboxBlockEntityMixin {
    @Shadow private ItemStack item;

    @Inject(method = "setTheItem", at = @At("HEAD"), cancellable = true)
    private void cardboard$stageDetachedRecord(ItemStack record, CallbackInfo ci) {
        if (((JukeboxBlockEntity) (Object) this).getLevel() == null) {
            this.item = record;
            ci.cancel();
        }
    }

    @WrapWithCondition(method = "setSongItemWithoutPlaying", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;updateNeighborsAt(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V"))
    private boolean cardboard$notifyPlacedJukebox(Level level, BlockPos pos, Block block) {
        return level != null;
    }
}
