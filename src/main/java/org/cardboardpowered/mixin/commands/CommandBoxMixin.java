package org.cardboardpowered.mixin.commands;

import com.mojang.brigadier.tree.CommandNode;
import java.util.function.Predicate;
import net.minecraft.commands.CommandBox;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.server.permissions.PermissionSetSupplier;
import org.cardboardpowered.impl.command.PluginRequirement;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CommandBox.class)
public abstract class CommandBoxMixin {
    @Shadow @Final private static Predicate<?> DEFAULT_ARGUMENT_PREDICATE;

    @Inject(method = "convertNodePermissionCheck", at = @At("HEAD"), cancellable = true)
    private static void cardboard$convertRequirement(Predicate<CommandSourceStack> original, CallbackInfoReturnable<Predicate<?>> cir) {
        if (original != DEFAULT_ARGUMENT_PREDICATE && !(original instanceof PermissionProviderCheck<?>)) {
            cir.setReturnValue(new PluginRequirement(original));
        }
    }

    @Inject(method = "canNodeRun", at = @At("HEAD"), cancellable = true)
    private static void cardboard$testRequirement(CommandNode<?> node, PermissionSetSupplier source, CallbackInfoReturnable<Boolean> cir) {
        if (node.getRequirement() instanceof PluginRequirement plugin) cir.setReturnValue(plugin.test(source));
    }
}
