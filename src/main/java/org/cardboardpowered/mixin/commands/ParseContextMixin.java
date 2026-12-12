package org.cardboardpowered.mixin.commands;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseContext;
import net.minecraft.server.level.ServerPlayer;
import org.cardboardpowered.bridge.commands.CommandContextBridge;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = ParseContext.class, priority = 500)
public interface ParseContextMixin {
    // Fabric Permissions can replace the result with ExtendedParseContext at RETURN.
    // Bind only after the factory and its return-value modifiers have finished.
    @WrapMethod(method = "of(Lnet/minecraft/commands/CommandSourceStack;)Lnet/minecraft/commands/ParseContext;")
    private static ParseContext cardboard$source(CommandSourceStack source, Operation<ParseContext> original) {
        ParseContext result = original.call(source);
        CommandContextBridge.attach(result, source);
        return result;
    }

    @WrapMethod(method = "of(Lnet/minecraft/server/level/ServerPlayer;)Lnet/minecraft/commands/ParseContext;")
    private static ParseContext cardboard$player(ServerPlayer player, Operation<ParseContext> original) {
        ParseContext result = original.call(player);
        CommandContextBridge.attach(result, player.createCommandSourceStack());
        return result;
    }
}
