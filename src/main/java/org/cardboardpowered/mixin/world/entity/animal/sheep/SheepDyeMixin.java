package org.cardboardpowered.mixin.world.entity.animal.sheep;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import org.bukkit.Bukkit;
import org.bukkit.event.entity.SheepDyeWoolEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Sheep.class)
public abstract class SheepDyeMixin {
    @Inject(method = "mobInteract", cancellable = true, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/animal/sheep/Sheep;setColor(Lnet/minecraft/world/item/DyeColor;)V"))
    private void cardboard$dye(Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        Sheep sheep = (Sheep) (Object) this;
        if (sheep.level().isClientSide()) return;
        var item = player.getItemInHand(hand);
        var dye = item.get(DataComponents.DYE);
        if (dye == null) return;
        var color = org.bukkit.DyeColor.getByWoolData((byte) dye.getId());
        var event = new SheepDyeWoolEvent((org.bukkit.entity.Sheep) sheep.getBukkitEntity(), color,
                (org.bukkit.entity.Player) player.getBukkitEntity());
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            cir.setReturnValue(InteractionResult.PASS);
        } else if (color != event.getColor()) {
            sheep.setColor(DyeColor.byId(event.getColor().getWoolData()));
            item.shrink(1);
            cir.setReturnValue(InteractionResult.SUCCESS);
        }
    }
}
