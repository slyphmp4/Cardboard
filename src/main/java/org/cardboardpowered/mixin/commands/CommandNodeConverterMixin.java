package org.cardboardpowered.mixin.commands;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.brigadier.tree.CommandNode;
import org.cardboardpowered.impl.command.NativeCommandTree;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.commands.CommandBox$NodeConverter")
public abstract class CommandNodeConverterMixin {
    @ModifyExpressionValue(method = "cloneNode", at = @At(value = "INVOKE",
        target = "Lcom/mojang/brigadier/builder/ArgumentBuilder;build()Lcom/mojang/brigadier/tree/CommandNode;"))
    private CommandNode<?> cardboard$restoreParser(CommandNode<?> rebuilt, @Local(argsOnly = true, ordinal = 0) CommandNode<?> source) {
        return NativeCommandTree.inheritParser(source, rebuilt);
    }
}
