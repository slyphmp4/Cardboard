package org.cardboardpowered.mixin.server.network;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.cardboardpowered.bridge.world.inventory.AbstractContainerMenuBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class MenuValidatorMixin {
    @WrapOperation(method = {"handleRenameItem", "handleSelectTrade", "handleSetBeaconPacket",
        "handleContainerClick", "handlePlaceRecipe", "handleContainerButtonClick"}, require = 6, at = {
        @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;stillValid(Lnet/minecraft/world/entity/player/Player;)Z"),
        @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AnvilMenu;stillValid(Lnet/minecraft/world/entity/player/Player;)Z"),
        @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/MerchantMenu;stillValid(Lnet/minecraft/world/entity/player/Player;)Z")
    })
    private boolean cardboard$validateAction(@Coerce AbstractContainerMenu menu, Player player, Operation<Boolean> original) {
        return original.call(menu, player) && ((AbstractContainerMenuBridge) menu).cardboard$canView(player);
    }
}
