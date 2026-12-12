package org.cardboardpowered.bridge.commands;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSetSupplier;

public interface CommandContextBridge {
    void cardboard$setSource(CommandSourceStack source);
    CommandSourceStack cardboard$getSource();

    // Fabric and other mods may substitute their own ParseContext implementation.
    // Weak, identity-based keys keep separate parses distinct even if their values compare equal.
    final class Sources {
        private Sources() {}
        private static final java.util.concurrent.ConcurrentMap<net.minecraft.commands.ParseContext, CommandSourceStack> owners =
                new com.google.common.collect.MapMaker().weakKeys().makeMap();
    }

    static void attach(net.minecraft.commands.ParseContext context, CommandSourceStack source) {
        if (context instanceof CommandContextBridge bridge) bridge.cardboard$setSource(source);
        else Sources.owners.put(context, source);
    }

    static CommandSourceStack source(PermissionSetSupplier supplier) {
        if (supplier instanceof CommandSourceStack stack) return stack;
        if (supplier instanceof CommandContextBridge bridge) return bridge.cardboard$getSource();
        if (supplier instanceof net.minecraft.commands.ParseContext parsed) {
            var owner = Sources.owners.get(parsed);
            if (owner != null) return owner;
        }
        if (supplier instanceof SuggestionContext context && context.entity() instanceof ServerPlayer player) {
            return player.createCommandSourceStack();
        }
        return null;
    }
}
