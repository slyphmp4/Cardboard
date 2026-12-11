package org.cardboardpowered.mixin.commands;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.suggestions.CustomSuggestion;
import net.minecraft.commands.suggestions.SuggestionProviders;
import org.cardboardpowered.impl.command.ClientCommandArgumentSerialization;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

// Normalize the client view before Mojang's strict castOrThrow checks.
@Mixin(targets = "net.minecraft.commands.SuggestionBox$SuggestionNodeConverter")
public abstract class SuggestionNodeConverterMixin {
    @ModifyVariable(method = "convert(Lcom/mojang/brigadier/arguments/ArgumentType;)Lcom/mojang/brigadier/arguments/ArgumentType;",
        at = @At("HEAD"), argsOnly = true)
    private ArgumentType<?> cardboard$clientArgument(ArgumentType<?> type) {
        return ClientCommandArgumentSerialization.forClient(type);
    }

    @ModifyVariable(method = "convert(Lcom/mojang/brigadier/suggestion/SuggestionProvider;)Lcom/mojang/brigadier/suggestion/SuggestionProvider;",
        at = @At("HEAD"), argsOnly = true)
    private SuggestionProvider<CommandSourceStack> cardboard$serverSuggestions(SuggestionProvider<CommandSourceStack> provider) {
        if (provider instanceof CustomSuggestion.BrigadierWrapper<?>) return provider;
        return SuggestionProviders.serverOnly((server, context, builder) -> {
            if (!(context.getSource().entity() instanceof net.minecraft.server.level.ServerPlayer player)) return builder.buildFuture();
            @SuppressWarnings("unchecked")
            var legacy = (com.mojang.brigadier.context.CommandContext<CommandSourceStack>) (Object) context;
            return provider.getSuggestions(legacy.copyFor(player.createCommandSourceStack()), builder);
        });
    }
}
