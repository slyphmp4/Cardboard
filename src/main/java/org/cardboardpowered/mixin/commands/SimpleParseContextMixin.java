package org.cardboardpowered.mixin.commands;

import net.minecraft.commands.CommandSourceStack;
import org.cardboardpowered.bridge.commands.CommandContextBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(targets = "net.minecraft.commands.ParseContext$Simple")
public abstract class SimpleParseContextMixin implements CommandContextBridge {
    @Unique private CommandSourceStack cardboard$source;

    @Override public CommandSourceStack cardboard$getSource() { return this.cardboard$source; }
    @Override public void cardboard$setSource(CommandSourceStack source) { this.cardboard$source = source; }
}
