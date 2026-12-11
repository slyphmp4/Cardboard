package org.cardboardpowered.mixin.commands;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.brigadier.tree.RootCommandNode;
import java.util.LinkedHashSet;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(SuggestionBox.class)
public abstract class SuggestionBoxMixin {
    @ModifyArg(method = "toPacket", index = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket;<init>(Lcom/mojang/brigadier/tree/RootCommandNode;Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket$NodeInspector;)V"))
    private RootCommandNode<?> cardboard$filterCommands(RootCommandNode<?> root, @Local(argsOnly = true) ServerPlayer player) {
        var labels = new LinkedHashSet<String>();
        for (var child : root.getChildren()) labels.add(child.getName());
        var event = new PlayerCommandSendEvent((Player) player.getBukkitEntity(), labels);
        CraftEventFactory.callEvent(event);
        root.getChildren().removeIf(child -> !event.getCommands().contains(child.getName()));
        return root;
    }
}
