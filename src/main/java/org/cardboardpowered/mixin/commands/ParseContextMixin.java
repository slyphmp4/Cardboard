package org.cardboardpowered.mixin.commands;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseContext;
import net.minecraft.server.level.ServerPlayer;
import org.cardboardpowered.bridge.commands.CommandContextBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ParseContext.class)
public interface ParseContextMixin {
    @Inject(method = "of(Lnet/minecraft/commands/CommandSourceStack;)Lnet/minecraft/commands/ParseContext;", at = @At("RETURN"))
    private static void cardboard$source(CommandSourceStack source, CallbackInfoReturnable<ParseContext> cir) {
        ((CommandContextBridge) cir.getReturnValue()).cardboard$setSource(source);
    }

    @Inject(method = "of(Lnet/minecraft/server/level/ServerPlayer;)Lnet/minecraft/commands/ParseContext;", at = @At("RETURN"))
    private static void cardboard$player(ServerPlayer player, CallbackInfoReturnable<ParseContext> cir) {
        ((CommandContextBridge) cir.getReturnValue()).cardboard$setSource(player.createCommandSourceStack());
    }
}
