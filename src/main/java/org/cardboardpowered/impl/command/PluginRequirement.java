package org.cardboardpowered.impl.command;

import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.permissions.PermissionSetSupplier;
import org.cardboardpowered.bridge.commands.CommandContextBridge;
import org.cardboardpowered.bridge.commands.RestrictedCommandPredicate;

/** Never substitute an operator or console when the actual command source is unavailable. */
public record PluginRequirement(Predicate<CommandSourceStack> delegate)
        implements Predicate<PermissionSetSupplier>, RestrictedCommandPredicate {
    @Override public boolean test(PermissionSetSupplier supplier) {
        CommandSourceStack stack = CommandContextBridge.source(supplier);
        return stack != null && this.delegate.test(stack);
    }

    @Override public boolean restricted() {
        return !(this.delegate instanceof RestrictedCommandPredicate explicit) || explicit.restricted();
    }
}
