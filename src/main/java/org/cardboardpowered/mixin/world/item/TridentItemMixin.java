package org.cardboardpowered.mixin.world.item;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Cancellable;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TridentItem;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.util.Vector;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
import org.cardboardpowered.util.MixinInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@MixinInfo(events = {"PlayerRiptideEvent"})
@Mixin(TridentItem.class)
public abstract class TridentItemMixin {
    @WrapOperation(method = "releaseUsing", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;push(DDD)V"))
    private void cardboard$riptide(Player player, double x, double y, double z, Operation<Void> original,
            @Local(argsOnly = true) ItemStack stack, @Cancellable CallbackInfoReturnable<Boolean> cir) {
        if (!player.level().isClientSide()) {
            var event = new PlayerRiptideEvent((org.bukkit.entity.Player) ((EntityBridge) player).getBukkitEntity(),
                    CraftItemStack.asCraftMirror(stack), new Vector(x, y, z));
            if (!event.callEvent()) {
                cir.setReturnValue(false);
                return;
            }
        }
        original.call(player, x, y, z);
    }
}
