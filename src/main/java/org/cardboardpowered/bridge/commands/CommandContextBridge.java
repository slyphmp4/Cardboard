package org.cardboardpowered.bridge.commands;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSetSupplier;

public interface CommandContextBridge {
    void cardboard$setSource(CommandSourceStack source);
    CommandSourceStack cardboard$getSource();

    static CommandSourceStack source(PermissionSetSupplier supplier) {
        if (supplier instanceof CommandSourceStack stack) return stack;
        if (supplier instanceof CommandContextBridge bridge) return bridge.cardboard$getSource();
        if (supplier instanceof SuggestionContext context && context.entity() instanceof ServerPlayer player) {
            return player.createCommandSourceStack();
        }
        return null;
    }
}
