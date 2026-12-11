package org.cardboardpowered.mixin.world.item;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.Level;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.cardboardpowered.util.MixinInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import org.cardboardpowered.bridge.world.entity.EntityBridge;

@MixinInfo(events = {"PlayerRiptideEvent"})
@Mixin(TridentItem.class)
public class TridentItemMixin {

    @Inject(method = "releaseUsing", cancellable = true, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/player/Player;push(DDD)V"))
    private void cardboard$riptide(ItemStack stack, Level level, LivingEntity user, int ticks,
            CallbackInfoReturnable<Boolean> cir,
            @com.llamalad7.mixinextras.sugar.Local(ordinal = 0) double x,
            @com.llamalad7.mixinextras.sugar.Local(ordinal = 1) double y,
            @com.llamalad7.mixinextras.sugar.Local(ordinal = 2) double z) {
        if (level.isClientSide()) return;
        var event = new PlayerRiptideEvent((Player) user.getBukkitEntity(), CraftItemStack.asCraftMirror(stack),
                new org.bukkit.util.Vector(x, y, z));
        event.getPlayer().getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) cir.setReturnValue(false);
    }
}
