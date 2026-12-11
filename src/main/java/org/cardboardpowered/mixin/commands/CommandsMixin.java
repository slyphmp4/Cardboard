/**
 * CardboardPowered - Bukkit/Spigot for Fabric
 * Copyright (C) CardboardPowered.org and contributors
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 */
package org.cardboardpowered.mixin.commands;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.permissions.PermissionProviderCheck;
import org.cardboardpowered.bridge.commands.CommandsBridge;
import org.cardboardpowered.bridge.commands.PermissionProviderCheckBridge;
import org.cardboardpowered.impl.command.NativeCommandTree;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Commands.class)
public abstract class CommandsMixin implements CommandsBridge {
    @Unique private CommandDispatcher<CommandSourceStack> cardboard$dispatcher;

    @Override
    public CommandDispatcher<CommandSourceStack> cardboard$dispatcher() {
        return this.cardboard$dispatcher;
    }

    // 26.4 builds the two downstream trees from a constructor-local dispatcher.
    @Redirect(method = "<init>", at = @At(value = "NEW", target = "com/mojang/brigadier/CommandDispatcher"))
    private CommandDispatcher<CommandSourceStack> cardboard$nativeArgumentRoot() {
        return this.cardboard$dispatcher = new CommandDispatcher<>(new NativeCommandTree.Root<>());
    }

    @org.spongepowered.asm.mixin.injection.Inject(method = "<init>", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/commands/SuggestionBox;fromFullTree(Lcom/mojang/brigadier/CommandDispatcher;)Lnet/minecraft/commands/SuggestionBox;"))
    private void cardboard$bindPermissions(org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        for (var node : this.cardboard$dispatcher.getRoot().getChildren()) {
            if (node.getRequirement() instanceof PermissionProviderCheck<?> check) {
                ((PermissionProviderCheckBridge) (Object) check).cardboard$setVanillaNode(node);
            }
        }
    }
}
