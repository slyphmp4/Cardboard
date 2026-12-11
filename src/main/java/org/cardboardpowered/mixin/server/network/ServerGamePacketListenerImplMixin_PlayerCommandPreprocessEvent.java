package org.cardboardpowered.mixin.server.network;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseBox;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.cardboardpowered.CardboardConfig;
import org.cardboardpowered.bridge.server.network.ServerGamePacketListenerImplBridge;
import org.cardboardpowered.impl.util.LazyPlayerSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ServerGamePacketListenerImpl.class, priority = 800)
public abstract class ServerGamePacketListenerImplMixin_PlayerCommandPreprocessEvent implements ServerGamePacketListenerImplBridge {
    @Shadow public ServerPlayer player;

    // Run after signature and last-seen validation. Rewritten text must never inherit a signature.
    @WrapOperation(method = {"performUnsignedChatCommand", "performSignedChatCommand"}, require = 2,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/commands/Commands;performCommand(Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/commands/ParseBox$Result;Ljava/lang/String;)V"))
    private void cardboard$preprocess(CommandSourceStack source, ParseBox.Result parsed, String command, Operation<Void> original) {
        var event = new PlayerCommandPreprocessEvent(this.getPlayer(), "/" + command, new LazyPlayerSet(CraftServer.server));
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return;
        String message = event.getMessage();
        if (!message.startsWith("/") || message.length() == 1) return;
        String edited = message.substring(1);
        if (CardboardConfig.REGISTRY_COMMAND_FIX) {
            Bukkit.dispatchCommand(this.getPlayer(), edited);
        } else if (command.equals(edited)) {
            original.call(source, parsed, command);
        } else {
            source.getServer().getCommands().performPrefixedCommand(this.player.createCommandSourceStack(), edited);
        }
    }
}
